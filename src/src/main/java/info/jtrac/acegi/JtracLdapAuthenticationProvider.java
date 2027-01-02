/*
 * Copyright 2002-2005 the original author or authors.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package info.jtrac.acegi;

import info.jtrac.Jtrac;
import info.jtrac.domain.User;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Hashtable;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import javax.naming.Context;
import javax.naming.NamingEnumeration;
import javax.naming.directory.Attribute;
import javax.naming.directory.Attributes;
import javax.naming.directory.SearchControls;
import javax.naming.directory.SearchResult;
import javax.naming.ldap.Control;
import javax.naming.ldap.InitialLdapContext;
import javax.naming.ldap.LdapContext;

import org.acegisecurity.Authentication;
import org.acegisecurity.AuthenticationException;
import org.acegisecurity.providers.AuthenticationProvider;
import org.acegisecurity.providers.UsernamePasswordAuthenticationToken;
import org.acegisecurity.userdetails.UserDetails;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.InitializingBean;

/**
 * custom simple LDAP integration approach, where only authentication
 * is expected from LDAP, Space allocations have to be performed within JTrac only
 *
 * we are not using Acegi LDAP support because
 * a) it does not appear to support binding _as_ the user signing in 
 *    as opposed to a "hardcoded" user and password which is not very nice
 * b) easier to configure, customize and extend in the future
 *
 * two extensions added on top of the original 2.3.3 version (hut.8 / hut.9):
 * 1) on a successful bind the display name and the email address of the directory
 *    entry are copied into the local jtrac user record (bugzero style)
 * 2) the connection settings and the attribute mapping can be edited at runtime from
 *    the "configuration" screen of jtrac (options -> settings), no restart required
 *
 * hut.13 (safety audit):
 * 3) the effective settings of a login attempt are carried in an immutable
 *    LdapRuntimeConfig object instead of being written into the shared fields of
 *    this singleton provider, two logins at the same time used to be able to read
 *    each other's search base / attribute list
 * 4) the login name is validated against a whitelist before it is concatenated
 *    into an LDAP filter, and it is filter escaped as well
 * 5) synchronized name / email are truncated to the column width instead of
 *    failing the whole update
 */
public class JtracLdapAuthenticationProvider implements AuthenticationProvider, InitializingBean {

    private final Logger logger = LoggerFactory.getLogger(getClass());

    /** jtrac config keys that override the values wired in from jtrac.properties */
    private static final String CONFIG_URL = "ldap.url";
    private static final String CONFIG_SEARCH_BASE = "ldap.searchBase";
    private static final String CONFIG_AD_DOMAIN = "ldap.activeDirectoryDomain";
    private static final String CONFIG_SEARCH_KEY = "ldap.searchKey";
    private static final String CONFIG_NAME_ATTRIBUTES = "ldap.nameAttributes";
    private static final String CONFIG_MAIL_KEY = "ldap.mailKey";

    /** default order used to pick the person name out of the directory entry */
    private static final String DEFAULT_NAME_ATTRIBUTES = "gecos,displayName,cn";

    /** users.name and users.email are varchar(50), see jtrac.hbm.xml */
    private static final int MAX_SYNCED_LENGTH = 50;

    /**
     * a login name is used as an rdn value inside the bind dn and inside the
     * search filter, so it must not be able to contain ldap syntax
     */
    private static final Pattern LOGIN_NAME_WHITELIST = Pattern.compile("^[A-Za-z0-9._@-]{1,64}$");

    private Jtrac jtrac;
    private String ldapUrl;
    private String activeDirectoryDomain;
    private String searchBase;
    private String searchKey;
    private String displayNameKey = "cn";
    private String mailKey = "mail";
    private String[] otherReturningAttributes;

    // values as configured in spring / jtrac.properties, used when the database config is empty
    private String startupLdapUrl;
    private String startupSearchBase;
    private String startupActiveDirectoryDomain;
    private String startupSearchKey;
    private String startupMailKey;
    private String startupNameAttributes = DEFAULT_NAME_ATTRIBUTES;

    // please refer http://forum.java.sun.com/thread.jspa?threadID=726601&tstart=0
    // for the Active Directory LDAP Fast Bind Control approach used here
    private Control control = new Control() {
        public byte[] getEncodedValue() {
            return null;
        }
        public String getID() {
            return "1.2.840.113556.1.4.1781";
        }
        public boolean isCritical() {
            return true;
        }            
    };    
    
    public void setJtrac(Jtrac jtrac) {
        this.jtrac = jtrac;
    }    

    public void setLdapUrl(String ldapUrl) {
        this.ldapUrl = ldapUrl;
    }

    public void setActiveDirectoryDomain(String activeDirectoryDomain) {
        this.activeDirectoryDomain = activeDirectoryDomain;
    }

    public void setSearchBase(String searchBase) {
        this.searchBase = searchBase;
    }

    public void setSearchKey(String searchKey) {
        this.searchKey = searchKey;
    }

    public void setDisplayNameKey(String displayNameKey) {
        this.displayNameKey = displayNameKey;
    }

    public void setMailKey(String mailKey) {
        this.mailKey = mailKey;
    }    

    /**
     * comma separated list of directory attributes to pick the user name from,
     * the first non empty one wins, e.g. "gecos,displayName,cn"
     */
    public void setNameAttributes(String nameAttributes) {
        this.startupNameAttributes = nameAttributes;
    }

    public void setOtherReturningAttributes(String[] otherReturningAttributes) {
        this.otherReturningAttributes = otherReturningAttributes;
    }

    /**
     * when true (the default) the display name and email of the directory entry are
     * copied into the local jtrac user record on every successful login, which is how
     * renaming or changing a mailbox in the directory flows into jtrac automatically
     */
    public void setSyncUserAttributes(boolean syncUserAttributes) {
        this.syncUserAttributes = syncUserAttributes;
    }

    private boolean syncUserAttributes = true;
    
    public boolean supports(Class clazz) {
        return UsernamePasswordAuthenticationToken.class.isAssignableFrom(clazz);
    }    
    
    public Authentication authenticate(Authentication authentication) {
        if (!supports(authentication.getClass())) {
            return null;
        }
        String loginName = authentication.getName();
        if (!isAcceptableLoginName(loginName)) {
            // not an ldap shaped login name, do not even build a filter out of it
            logger.warn("rejecting ldap login, login name does not match the whitelist");
            return null;
        }
        LdapRuntimeConfig config = runtimeConfig();
        logger.debug("attempting authentication via LDAP, url = '" + config.ldapUrl + "', searchBase = '"
                + config.searchBase + "', searchKey = '" + config.searchKey + "', nameAttributes = '"
                + config.nameAttributes + "', mailKey = '" + config.mailKey + "'");
        Map<String, String> attributes = null;
        try {
            attributes = bind(config, loginName, authentication.getCredentials().toString());
        } catch(Exception e) {
            logger.debug("bind failed: " + e);
            logger.debug("returning null from ldap authentication provider");
            return null;            
        }
        logger.debug("user details retrieved from LDAP, now checking local database");
        if (syncUserAttributes) {
            try {
                syncUserProfile(config, loginName, attributes);
            } catch(Exception e) {
                // a profile refresh problem must never block an otherwise valid login
                logger.warn("could not sync ldap attributes to jtrac user '" + loginName + "': " + e);
            }
        }
        UserDetails userDetails = null;
        try {
             userDetails = jtrac.loadUserByUsername(loginName);
        } catch(AuthenticationException ae) { // catch just to log, then re-throw as-is
            logger.debug("ldap user not allocated to any Spaces within JTrac");
            throw ae;
        }
        return new UsernamePasswordAuthenticationToken(userDetails, "", userDetails.getAuthorities());     
    }

    private static boolean isAcceptableLoginName(String loginName) {
        return loginName != null && LOGIN_NAME_WHITELIST.matcher(loginName).matches();
    }

    /**
     * the ldap connection details and the attribute mapping can be overridden at
     * runtime from the jtrac configuration screen, so that an administrator does not
     * have to touch jtrac.properties (and restart the container) for such a change.
     * an empty database value always falls back to the value wired in from properties.
     *
     * the result is a fresh immutable object per login attempt: the provider is a
     * singleton and two concurrent logins must never share these values
     */
    private LdapRuntimeConfig runtimeConfig() {
        String url = effective(CONFIG_URL, startupLdapUrl);
        String base = effective(CONFIG_SEARCH_BASE, startupSearchBase);
        String domain = effective(CONFIG_AD_DOMAIN, startupActiveDirectoryDomain);
        String adDomain = (domain == null || domain.trim().length() == 0) ? null : domain.trim();
        String mail = effective(CONFIG_MAIL_KEY, startupMailKey);
        String key;
        if (startupSearchKey != null) {
            // explicitly wired in spring, do not override
            key = startupSearchKey;
        } else {
            key = effective(CONFIG_SEARCH_KEY, adDomain != null ? "sAMAccountName" : "uid");
        }
        String names = effective(CONFIG_NAME_ATTRIBUTES, startupNameAttributes);
        String[] returning = buildReturningAttributes(names, mail);
        return new LdapRuntimeConfig(url, base, adDomain, key, mail, names, returning);
    }

    private String effective(String key, String fallback) {
        try {
            String value = jtrac.loadConfig(key);
            if (value != null && value.trim().length() > 0) {
                return value.trim();
            }
        } catch(Exception e) {
            logger.debug("could not read jtrac config '" + key + "': " + e);
        }
        return fallback;
    }

    /**
     * copy the user name and the email address from the directory into the local jtrac
     * user row, bugzero style, so that an administrator only has to maintain people in
     * the directory. the name is taken from the first non empty attribute of the
     * configured list (default gecos,displayName,cn). only values that really differ
     * are written, and an empty directory attribute never wipes a locally maintained
     * value. space roles, password and preferences are left untouched.
     */
    private void syncUserProfile(LdapRuntimeConfig config, String loginName, Map<String, String> attributes) {
        if (attributes == null) {
            return;
        }
        String name = null;
        for(String attribute : splitAttributes(config.nameAttributes)) {
            name = trimToNull(attributes.get(attribute));
            if (name != null) {
                break;
            }
        }
        if (name == null && displayNameKey != null) {
            name = trimToNull(attributes.get(displayNameKey));
        }
        String mail = trimToNull(attributes.get(config.mailKey));
        if (name == null && mail == null) {
            // the directory entry has none of the mapped attributes, worth a warning
            // because it means every login silently leaves the local profile as is
            logger.warn("ldap entry of '" + loginName + "' returned no value for any of the mapped attributes '"
                    + config.nameAttributes + "' / '" + config.mailKey + "', nothing synced");
            return;
        }
        name = truncate(name, MAX_SYNCED_LENGTH, "name", loginName);
        mail = truncate(mail, MAX_SYNCED_LENGTH, "mail", loginName);
        User user = jtrac.loadUser(loginName);
        if (user == null) {
            return;
        }
        String newName = name != null && !name.equals(user.getName()) ? name : null;
        String newEmail = mail != null && !mail.equals(user.getEmail()) ? mail : null;
        if (newName == null && newEmail == null) {
            return;
        }
        int rows = jtrac.updateUserProfileFromLdap(user.getId(), newName, newEmail);
        logger.info("synced ldap attributes into jtrac user '" + loginName + "'"
                + " (name changed: " + (newName != null) + ", email changed: " + (newEmail != null)
                + ", rows: " + rows + ")");
    }

    /**
     * the target columns are varchar(50); a longer directory value would make the
     * update fail (and, since an exception here is swallowed, silently never sync
     * again). truncate and say so instead
     */
    private String truncate(String value, int max, String what, String loginName) {
        if (value == null || value.length() <= max) {
            return value;
        }
        logger.warn("ldap " + what + " of '" + loginName + "' is " + value.length()
                + " characters, truncated to " + max + " for the jtrac user record");
        return value.substring(0, max);
    }

    private static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.length() == 0 ? null : trimmed;
    }

    private static String[] splitAttributes(String commaSeparated) {
        if (commaSeparated == null) {
            return new String[0];
        }
        List list = new ArrayList();
        for(String part : commaSeparated.split(",")) {
            String trimmed = part.trim();
            if (trimmed.length() > 0 && !list.contains(trimmed)) {
                list.add(trimmed);
            }
        }
        return (String[]) list.toArray(new String[list.size()]);
    }

    private String[] buildReturningAttributes(String nameAttributeList, String mailAttribute) {
        Set keys = new LinkedHashSet();
        if (mailAttribute != null && mailAttribute.trim().length() > 0) {
            keys.add(mailAttribute.trim());
        }
        for(String attribute : splitAttributes(nameAttributeList)) {
            keys.add(attribute);
        }
        if (otherReturningAttributes != null) {
            for(String attribute : otherReturningAttributes) {
                if (attribute != null && attribute.trim().length() > 0) {
                    keys.add(attribute.trim());
                }
            }
        }
        return (String[]) keys.toArray(new String[keys.size()]);
    }

    /**
     * rfc 4515 filter escaping, so a login name can never add syntax to the filter
     */
    private static String escapeFilterValue(String value) {
        StringBuilder sb = new StringBuilder(value.length());
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            switch (c) {
                case '\\': sb.append("\\5c"); break;
                case '*': sb.append("\\2a"); break;
                case '(': sb.append("\\28"); break;
                case ')': sb.append("\\29"); break;
                case '\0': sb.append("\\00"); break;
                default: sb.append(c);
            }
        }
        return sb.toString();
    }

    /**
     * the name and mail attributes are returned always, the map allows us to support
     * getting arbitrary properties in the future, hopefully.
     * all values come from the passed config, nothing is read from the shared fields
     */
    private Map<String, String> bind(LdapRuntimeConfig config, String loginName, String password) throws Exception {
        Hashtable env = new Hashtable();
        env.put(Context.INITIAL_CONTEXT_FACTORY, "com.sun.jndi.ldap.LdapCtxFactory");        
        env.put(Context.PROVIDER_URL, config.ldapUrl);
        env.put(Context.SECURITY_AUTHENTICATION, "simple");
        LdapContext ctx = null;
        if(config.activeDirectoryDomain != null) { // we are using Active Directory            
            Control[] controls = new Control[] {control};
            ctx = new InitialLdapContext(env, controls);
            logger.debug("Active Directory LDAP context initialized");            
            ctx.addToEnvironment(Context.SECURITY_PRINCIPAL, config.activeDirectoryDomain + "\\" + loginName);
            ctx.addToEnvironment(Context.SECURITY_CREDENTIALS, password);
            // javax.naming.AuthenticationException
            ctx.reconnect(controls);
            logger.debug("Active Directory LDAP bind successful");            
        } else { // standard LDAP            
            env.put(Context.SECURITY_PRINCIPAL, config.searchKey + "=" + escapeFilterValue(loginName) + "," + config.searchBase);
            env.put(Context.SECURITY_CREDENTIALS, password);
            ctx = new InitialLdapContext(env, null);
            logger.debug("Standard LDAP bind successful");
        }              
        SearchControls sc = new SearchControls();
        sc.setSearchScope(SearchControls.SUBTREE_SCOPE);        
        sc.setReturningAttributes(config.returningAttributes);        
        NamingEnumeration results = ctx.search(config.searchBase,
                config.searchKey + "=" + escapeFilterValue(loginName), sc);
        while(results.hasMoreElements()) {
            SearchResult sr = (SearchResult) results.next();
            Attributes attrs = sr.getAttributes();
            logger.debug("attributes: " + attrs);
            Map<String, String> map = new HashMap<String, String>(config.returningAttributes.length);
            for(String key : config.returningAttributes) {
                Attribute attr = attrs.get(key);
                if (attr != null) {
                    map.put(key, (String) attr.get());
                }
            }
            return map; // there should be only one anyway            
        }
        // if we reached here, there was no search result
        throw new Exception("no results returned from ldap");
    }    
    
    // one-time init routine normally called by Spring as InitializingBean
    // but when we use a custom FactoryBean, we have to call this manually
    public void afterPropertiesSet() {
        startupLdapUrl = ldapUrl;
        startupSearchBase = searchBase;
        startupActiveDirectoryDomain = (activeDirectoryDomain == null || activeDirectoryDomain.trim().length() == 0)
                ? null : activeDirectoryDomain.trim();
        startupMailKey = (mailKey == null || mailKey.trim().length() == 0) ? "mail" : mailKey.trim();
        if (startupNameAttributes == null || startupNameAttributes.trim().length() == 0) {
            startupNameAttributes = DEFAULT_NAME_ATTRIBUTES;
        }
        startupNameAttributes = startupNameAttributes.trim();
        startupSearchKey = (searchKey == null || searchKey.trim().length() == 0) ? null : searchKey.trim();
        logger.info("ldap authentication provider initialized searchKey = '" + startupSearchKey + "'"
                + ", searchBase = '" + startupSearchBase + "', activeDirectoryDomain = '" + startupActiveDirectoryDomain
                + "', ldapUrl = '" + startupLdapUrl + "', nameAttributes = '" + startupNameAttributes + "'"
                + ", mailKey = '" + startupMailKey + "'");
    }

    /**
     * immutable snapshot of everything one login attempt needs, so the singleton
     * provider keeps no mutable per-request state
     */
    private static final class LdapRuntimeConfig {

        private final String ldapUrl;
        private final String searchBase;
        private final String activeDirectoryDomain;
        private final String searchKey;
        private final String mailKey;
        private final String nameAttributes;
        private final String[] returningAttributes;

        private LdapRuntimeConfig(String ldapUrl, String searchBase, String activeDirectoryDomain,
                String searchKey, String mailKey, String nameAttributes, String[] returningAttributes) {
            this.ldapUrl = ldapUrl;
            this.searchBase = searchBase;
            this.activeDirectoryDomain = activeDirectoryDomain;
            this.searchKey = searchKey;
            this.mailKey = mailKey;
            this.nameAttributes = nameAttributes;
            this.returningAttributes = returningAttributes;
        }
    }
}
