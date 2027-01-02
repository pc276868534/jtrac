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

    private Jtrac jtrac;
    private String ldapUrl;
    private String activeDirectoryDomain;
    private String searchBase;
    private String searchKey;
    private String displayNameKey = "cn";
    private String mailKey = "mail";
    private String[] otherReturningAttributes;
    private String[] returningAttributes;

    // values as configured in spring / jtrac.properties, used when the database config is empty
    private String startupLdapUrl;
    private String startupSearchBase;
    private String startupActiveDirectoryDomain;
    private String startupSearchKey;
    private String startupMailKey;
    private String startupNameAttributes = DEFAULT_NAME_ATTRIBUTES;

    // effective values for the current login attempt
    private String nameAttributes = DEFAULT_NAME_ATTRIBUTES;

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
        this.nameAttributes = nameAttributes;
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
        refreshRuntimeConfig();
        logger.debug("attempting authentication via LDAP, url = '" + ldapUrl + "', searchBase = '" + searchBase
                + "', searchKey = '" + searchKey + "', nameAttributes = '" + nameAttributes + "'"
                + ", mailKey = '" + mailKey + "'");
        Map<String, String> attributes = null;
        try {
            attributes = bind(authentication.getName(), authentication.getCredentials().toString());
        } catch(Exception e) {
            logger.debug("bind failed: " + e);
            logger.debug("returning null from ldap authentication provider");
            return null;            
        }
        logger.debug("user details retrieved from LDAP, now checking local database");
        if (syncUserAttributes) {
            try {
                syncUserProfile(authentication.getName(), attributes);
            } catch(Exception e) {
                // a profile refresh problem must never block an otherwise valid login
                logger.warn("could not sync ldap attributes to jtrac user '" + authentication.getName() + "': " + e);
            }
        }
        UserDetails userDetails = null;
        try {
             userDetails = jtrac.loadUserByUsername(authentication.getName());
        } catch(AuthenticationException ae) { // catch just to log, then re-throw as-is
            logger.debug("ldap user not allocated to any Spaces within JTrac");
            throw ae;
        }
        return new UsernamePasswordAuthenticationToken(userDetails, "", userDetails.getAuthorities());     
    }

    /**
     * the ldap connection details and the attribute mapping can be overridden at
     * runtime from the jtrac configuration screen, so that an administrator does not
     * have to touch jtrac.properties (and restart the container) for such a change.
     * an empty database value always falls back to the value wired in from properties.
     */
    private void refreshRuntimeConfig() {
        ldapUrl = effective(CONFIG_URL, startupLdapUrl);
        searchBase = effective(CONFIG_SEARCH_BASE, startupSearchBase);
        String domain = effective(CONFIG_AD_DOMAIN, startupActiveDirectoryDomain);
        activeDirectoryDomain = (domain == null || domain.trim().length() == 0) ? null : domain.trim();
        mailKey = effective(CONFIG_MAIL_KEY, startupMailKey);
        if (startupSearchKey != null) {
            // explicitly wired in spring, do not override
            searchKey = startupSearchKey;
        } else {
            searchKey = effective(CONFIG_SEARCH_KEY, activeDirectoryDomain != null ? "sAMAccountName" : "uid");
        }
        nameAttributes = effective(CONFIG_NAME_ATTRIBUTES, startupNameAttributes);
        returningAttributes = buildReturningAttributes(nameAttributes, mailKey);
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
     * configured list (default gecos, displayName, cn). only values that really differ
     * are written, and an empty directory attribute never wipes a locally maintained
     * value. space roles, password and preferences are left untouched.
     */
    private void syncUserProfile(String loginName, Map<String, String> attributes) {
        if (attributes == null) {
            return;
        }
        String name = null;
        for(String attribute : splitAttributes(nameAttributes)) {
            name = trimToNull(attributes.get(attribute));
            if (name != null) {
                break;
            }
        }
        if (name == null && displayNameKey != null) {
            name = trimToNull(attributes.get(displayNameKey));
        }
        String mail = trimToNull(attributes.get(mailKey));
        if (name == null && mail == null) {
            return;
        }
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
     * the name and mail attributes are returned always, the map allows us to support
     * getting arbitrary properties in the future, hopefully
     */
    public Map<String, String> bind(String loginName, String password) throws Exception {        
        Hashtable env = new Hashtable();
        env.put(Context.INITIAL_CONTEXT_FACTORY, "com.sun.jndi.ldap.LdapCtxFactory");        
        env.put(Context.PROVIDER_URL, ldapUrl);
        env.put(Context.SECURITY_AUTHENTICATION, "simple");
        LdapContext ctx = null;
        if(activeDirectoryDomain != null) { // we are using Active Directory            
            Control[] controls = new Control[] {control};
            ctx = new InitialLdapContext(env, controls);
            logger.debug("Active Directory LDAP context initialized");            
            ctx.addToEnvironment(Context.SECURITY_PRINCIPAL, activeDirectoryDomain + "\\" + loginName);
            ctx.addToEnvironment(Context.SECURITY_CREDENTIALS, password);
            // javax.naming.AuthenticationException
            ctx.reconnect(controls);
            logger.debug("Active Directory LDAP bind successful");            
        } else { // standard LDAP            
            env.put(Context.SECURITY_PRINCIPAL, searchKey + "=" + loginName + "," + searchBase);
            env.put(Context.SECURITY_CREDENTIALS, password);
            ctx = new InitialLdapContext(env, null);
            logger.debug("Standard LDAP bind successful");
        }              
        SearchControls sc = new SearchControls();
        sc.setSearchScope(SearchControls.SUBTREE_SCOPE);        
        sc.setReturningAttributes(returningAttributes);        
        NamingEnumeration results = ctx.search(searchBase, searchKey + "=" + loginName, sc);
        while(results.hasMoreElements()) {
            SearchResult sr = (SearchResult) results.next();
            Attributes attrs = sr.getAttributes();
            logger.debug("attributes: " + attrs);
            Map<String, String> map = new HashMap<String, String>(returningAttributes.length);
            for(String key : returningAttributes) {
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
        if (nameAttributes == null || nameAttributes.trim().length() == 0) {
            nameAttributes = DEFAULT_NAME_ATTRIBUTES;
        }
        startupNameAttributes = nameAttributes.trim();
        startupSearchKey = (searchKey == null || searchKey.trim().length() == 0) ? null : searchKey.trim();

        activeDirectoryDomain = startupActiveDirectoryDomain;
        mailKey = startupMailKey;
        searchKey = startupSearchKey != null ? startupSearchKey
                : (activeDirectoryDomain != null ? "sAMAccountName" : "uid");
        returningAttributes = buildReturningAttributes(startupNameAttributes, startupMailKey);
        logger.info("ldap authentication provider initialized searchKey = '" + searchKey + "'"
                + ", searchBase = '" + searchBase + "', activeDirectoryDomain = '" + activeDirectoryDomain + "'"
                + ", ldapUrl = '" + ldapUrl + "', nameAttributes = '" + startupNameAttributes + "'"
                + ", mailKey = '" + startupMailKey + "'");
    }
    
}
