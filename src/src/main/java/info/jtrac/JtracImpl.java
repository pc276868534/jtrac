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

package info.jtrac;

import info.jtrac.domain.Attachment;
import info.jtrac.domain.BatchInfo;
import info.jtrac.domain.Config;
import info.jtrac.domain.Counts;
import info.jtrac.domain.CountsHolder;
import info.jtrac.domain.Field;
import info.jtrac.domain.GroupSpaceRole;
import info.jtrac.domain.History;
import info.jtrac.domain.Item;
import info.jtrac.domain.ItemItem;
import info.jtrac.domain.ItemRefId;
import info.jtrac.domain.ItemSearch;
import info.jtrac.domain.ItemUser;
import info.jtrac.domain.Metadata;
import info.jtrac.domain.Role;
import info.jtrac.domain.Space;
import info.jtrac.domain.SpaceSequence;
import info.jtrac.domain.State;
import info.jtrac.domain.StoredSearch;
import info.jtrac.domain.User;
import info.jtrac.domain.UserGroup;
import info.jtrac.domain.UserSpaceRole;
import info.jtrac.lucene.IndexSearcher;
import info.jtrac.lucene.Indexer;
import info.jtrac.mail.MailSender;
import info.jtrac.util.AttachmentUtils;
import info.jtrac.util.SaltedSha256PasswordEncoder;

import java.io.File;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.Set;

import org.acegisecurity.providers.encoding.PasswordEncoder;
import org.acegisecurity.userdetails.UserDetails;
import org.acegisecurity.userdetails.UsernameNotFoundException;

import org.springframework.context.MessageSource;
import org.springframework.util.StringUtils;

import org.apache.wicket.markup.html.form.upload.FileUpload;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Jtrac Service Layer implementation
 * This is where all the business logic is
 * For data persistence this delegates to JtracDao
 */
public class JtracImpl implements Jtrac {

    private static final Logger logger = LoggerFactory.getLogger(JtracImpl.class);

    private JtracDao dao;
    private PasswordEncoder passwordEncoder;
    private MailSender mailSender;
    private Indexer indexer;
    private IndexSearcher indexSearcher;
    private MessageSource messageSource;

    private Map<String, String> locales;
    private String defaultLocale = "en";
    private String releaseVersion;
    private String releaseTimestamp;
    private String jtracHome;
    private int attachmentMaxSizeInMb = 5;
    private int sessionTimeoutInMinutes = 30;

    public void setLocaleList(String[] array) {
        locales = new LinkedHashMap<String, String>();
        for(String localeString : array) {
            Locale locale = StringUtils.parseLocaleString(localeString);
            locales.put(localeString, localeString + " - " + locale.getDisplayName());
        }
        logger.info("available locales configured " + locales);
    }

    public void setDao(JtracDao dao) {
        this.dao = dao;
    }

    public void setPasswordEncoder(PasswordEncoder passwordEncoder) {
        this.passwordEncoder = passwordEncoder;
    }

    public void setIndexSearcher(IndexSearcher indexSearcher) {
        this.indexSearcher = indexSearcher;
    }

    public void setIndexer(Indexer indexer) {
        this.indexer = indexer;
    }

    public void setMessageSource(MessageSource messageSource) {
        this.messageSource = messageSource;
    }

    public void setReleaseTimestamp(String releaseTimestamp) {
        this.releaseTimestamp = releaseTimestamp;
    }

    public void setReleaseVersion(String releaseVersion) {
        this.releaseVersion = releaseVersion;
    }

    public void setJtracHome(String jtracHome) {
        this.jtracHome = jtracHome;
    }

    public String getJtracHome() {
        return jtracHome;
    }

    public int getAttachmentMaxSizeInMb() {
        return attachmentMaxSizeInMb;
    }

    public int getSessionTimeoutInMinutes() {
        return sessionTimeoutInMinutes;
    }

    /**
     * this has not been factored into the util package or a helper class
     * because it depends on the PasswordEncoder configured
     */
    public String generatePassword() {
        // 12 characters from a secure random source, the old implementation
        // derived the password from a timestamp seeded Random and from the md5 of
        // a single byte, which is guessable
        String alphabet = "abcdefghijkmnpqrstuvwxyzABCDEFGHJKLMNPQRSTUVWXYZ23456789";
        SecureRandom random = new SecureRandom();
        StringBuilder sb = new StringBuilder(12);
        for (int i = 0; i < 12; i++) {
            sb.append(alphabet.charAt(random.nextInt(alphabet.length())));
        }
        return sb.toString();
    }

    /**
     * this has not been factored into the util package or a helper class
     * because it depends on the PasswordEncoder configured
     */
    public String encodeClearText(String clearText) {
        return passwordEncoder.encodePassword(clearText, null);
    }

    public Map<String, String> getLocales() {
        return locales;
    }

    public String getDefaultLocale() {
        return defaultLocale;
    }

    /**
     * this is automatically called by spring init-method hook on
     * startup, also called whenever config is edited to refresh
     * TODO move config into a settings class to reduce service clutter
     */
    public void init() {
        Map<String, String> config = loadAllConfig();
        initDefaultLocale(config.get("locale.default"));
        initMailSender(config);
        initAttachmentMaxSize(config.get("attachment.maxsize"));
        initSessionTimeout(config.get("session.timeout"));
    }

    private void initMailSender(Map<String, String> config) {
        this.mailSender = new MailSender(config, messageSource, defaultLocale);
    }

    private void initDefaultLocale(String localeString) {
        if (localeString == null || !locales.containsKey(localeString)) {
            logger.warn("invalid default locale configured = '" + localeString + "', using " + this.defaultLocale);
        } else {
            this.defaultLocale = localeString;
        }
        logger.info("default locale set to '" + this.defaultLocale + "'");
    }

    private void initAttachmentMaxSize(String s) {
        try {
            this.attachmentMaxSizeInMb = Integer.parseInt(s);
        } catch(Exception e) {
            logger.warn("invalid attachment max size '" + s + "', using " + attachmentMaxSizeInMb);
        }
        logger.info("attachment max size set to " + this.attachmentMaxSizeInMb + " MB");
    }

    private void initSessionTimeout(String s) {
        try {
            this.sessionTimeoutInMinutes = Integer.parseInt(s);
        } catch(Exception e) {
            logger.warn("invalid session timeout '" + s + "', using " + this.sessionTimeoutInMinutes);
        }
        logger.info("session timeout set to " + this.sessionTimeoutInMinutes + " minutes");
    }

    //==========================================================================

    private Attachment getAttachment(FileUpload fileUpload) {
        if(fileUpload == null) {
            return null;
        }
        logger.debug("fileUpload not null");
        String fileName = AttachmentUtils.cleanFileName(fileUpload.getClientFileName());
        Attachment attachment = new Attachment();
        attachment.setFileName(fileName);
        dao.storeAttachment(attachment);
        attachment.setFilePrefix(attachment.getId());
        return attachment;
    }

    private void writeToFile(FileUpload fileUpload, Attachment attachment) {
        if(fileUpload == null) {
            return;
        }
        File file = AttachmentUtils.getFile(attachment, jtracHome);
        try {
            fileUpload.writeTo(file);
        } catch (Exception e) {
            throw new RuntimeException(e);
        }

    }

    public synchronized void storeItem(Item item, FileUpload fileUpload) {
        History history = new History(item);
        Attachment attachment = getAttachment(fileUpload);
        if(attachment != null) {
            item.add(attachment);
            history.setAttachment(attachment);
        }
        // timestamp can be set by import, then retain
        Date now = item.getTimeStamp();
        if(now == null) {
            now = new Date();
        }
        item.setTimeStamp(now);
        history.setTimeStamp(now);
        item.add(history);
        item.setSequenceNum(dao.loadNextSequenceNum(item.getSpace().getId()));
        // this will at the moment execute unnecessary updates (bug in Hibernate handling of "version" property)
        // se http://opensource.atlassian.com/projects/hibernate/browse/HHH-1401
        // TODO confirm if above does not happen anymore
        dao.storeItem(item);
        writeToFile(fileUpload, attachment);
        if(indexer != null) {
            indexer.index(item);
            indexer.index(history);
        }
        if (item.isSendNotifications()) {
            mailSender.send(item);
        }
    }

    public synchronized void storeItems(List<Item> items) {
        for(Item item : items) {
            item.setSendNotifications(false);
            if(item.getStatus() == State.CLOSED) {
                // we support CLOSED items for import also but for consistency
                // simulate the item first created OPEN and then being CLOSED
                item.setStatus(State.OPEN);
                History history = new History();
                history.setTimeStamp(item.getTimeStamp());
                // need to do this as storeHistoryForItem does some role checks
                // and so to avoid lazy initialization exception
                history.setLoggedBy(loadUser(item.getLoggedBy().getId()));
                history.setAssignedTo(item.getAssignedTo());
                history.setComment("-");
                history.setStatus(State.CLOSED);
                history.setSendNotifications(false);
                storeItem(item, null);
                storeHistoryForItem(item.getId(), history, null);
            } else {
                storeItem(item, null);
            }
        }
    }

    public synchronized void updateItem(Item item, User user) {
        logger.debug("update item called");
        History history = new History(item);
        history.setAssignedTo(null);
        history.setStatus(null);
        history.setLoggedBy(user);
        history.setComment(item.getEditReason());
        history.setTimeStamp(new Date());
        item.add(history);
        dao.storeItem(item);  // merge edits + history
        // TODO index?
        if (item.isSendNotifications()) {
            mailSender.send(item);
        }
    }

    public synchronized void storeHistoryForItem(long itemId, History history, FileUpload fileUpload) {
        Item item = dao.loadItem(itemId);
        // first apply edits onto item record before we change the item status
        // the item.getEditableFieldList routine depends on the current State of the item
        for(Field field : item.getEditableFieldList(history.getLoggedBy())) {
            Object value = history.getValue(field.getName());
            if (value != null) {
                item.setValue(field.getName(), value);
            }
        }
        if (history.getStatus() != null) {
            item.setStatus(history.getStatus());
            item.setAssignedTo(history.getAssignedTo()); // this may be null, when closing
        }
        item.setItemUsers(history.getItemUsers());
        // may have been set if this is an import
        if(history.getTimeStamp() == null) {
            history.setTimeStamp(new Date());
        }
        Attachment attachment = getAttachment(fileUpload);
        if(attachment != null) {
            item.add(attachment);
            history.setAttachment(attachment);
        }
        item.add(history);
        dao.storeItem(item);
        writeToFile(fileUpload, attachment);
        if(indexer != null) {
            indexer.index(history);
        }
        if (history.isSendNotifications()) {
            mailSender.send(item);
        }
    }

    public Item loadItem(long id) {
        return dao.loadItem(id);
    }

    public Item loadItemByRefId(String refId) {
        ItemRefId itemRefId = new ItemRefId(refId); // throws runtime exception if invalid id
        List<Item> items = dao.findItems(itemRefId.getSequenceNum(), itemRefId.getPrefixCode());
        if (items.size() == 0) {
            return null;
        }
        return items.get(0);
    }

    public History loadHistory(long id) {
        return dao.loadHistory(id);
    }

    public List<Item> findItems(ItemSearch itemSearch) {
        String searchText = itemSearch.getSearchText();
        if (searchText != null) {
            List<Long> hits = indexSearcher.findItemIdsContainingText(searchText);
            if (hits.size() == 0) {
                itemSearch.setResultCount(0);
                return Collections.<Item>emptyList();
            }
            itemSearch.setItemIds(hits);
        }
        return dao.findItems(itemSearch);
    }

    public int loadCountOfAllItems() {
        return dao.loadCountOfAllItems();
    }

    public List<Item> findAllItems(int firstResult, int batchSize) {
        return dao.findAllItems(firstResult, batchSize);
    }

    public void removeItem(Item item) {
        if(item.getRelatingItems() != null) {
            for(ItemItem itemItem : item.getRelatingItems()) {
                removeItemItem(itemItem);
            }
        }
        if(item.getRelatedItems() != null) {
            for(ItemItem itemItem : item.getRelatedItems()) {
                removeItemItem(itemItem);
            }
        }
        dao.removeItem(item);
    }

    public void removeItemItem(ItemItem itemItem) {
        dao.removeItemItem(itemItem);
    }

    public int loadCountOfRecordsHavingFieldNotNull(Space space, Field field) {
        return dao.loadCountOfRecordsHavingFieldNotNull(space, field);
    }

    public int bulkUpdateFieldToNull(Space space, Field field) {
        return dao.bulkUpdateFieldToNull(space, field);
    }

    public int loadCountOfRecordsHavingFieldWithValue(Space space, Field field, int optionKey) {
        return dao.loadCountOfRecordsHavingFieldWithValue(space, field, optionKey);
    }

    public int bulkUpdateFieldToNullForValue(Space space, Field field, int optionKey) {
        return dao.bulkUpdateFieldToNullForValue(space, field, optionKey);
    }

    public int loadCountOfRecordsHavingStatus(Space space, int status) {
        return dao.loadCountOfRecordsHavingStatus(space, status);
    }

    public int bulkUpdateStatusToOpen(Space space, int status) {
        return dao.bulkUpdateStatusToOpen(space, status);
    }

    public int bulkUpdateRenameSpaceRole(Space space, String oldRoleKey, String newRoleKey) {
        return dao.bulkUpdateRenameSpaceRole(space, oldRoleKey, newRoleKey);
    }

    public int bulkUpdateDeleteSpaceRole(Space space, String roleKey) {
        return dao.bulkUpdateDeleteSpaceRole(space, roleKey);
    }

    // =========  Acegi UserDetailsService implementation ==========
    public UserDetails loadUserByUsername(String loginName) {
        List<User> users = null;
        if (loginName.indexOf("@") != -1) {
            users = dao.findUsersByEmail(loginName);
        } else {
            users = dao.findUsersByLoginName(loginName);
        }
        if (users.size() == 0) {
            throw new UsernameNotFoundException("User not found for '" + loginName + "'");
        }
        logger.debug("loadUserByUserName success for '" + loginName + "'");
        User user = users.get(0);
        // if some spaces have guest access enabled, allocate these spaces as well
        Set<Space> userSpaces = user.getSpaces();
        logger.debug("user spaces: " + userSpaces);
        for(Space s : findSpacesWhereGuestAllowed()) {
            if(!userSpaces.contains(s)) {
                user.addSpaceWithRole(s, Role.ROLE_GUEST);

            }
        }
        for(UserSpaceRole usr : user.getSpaceRoles()) {
            logger.debug("UserSpaceRole: " + usr);
            // this is a hack, the effect of the next line would be to
            // override hibernate lazy loading and get the space and associated metadata.
            // since this only happens only once on authentication and simplifies a lot of
            // code later because the security principal is "fully prepared",
            // this is hopefully pardonable.  The downside is that there may be as many extra db hits
            // as there are spaces allocated for the user.  Hibernate caching should alleviate this
            usr.isAbleToCreateNewItem();
        }
        return user;
    }

    public User loadUser(long id) {
        return dao.loadUser(id);
    }

    public User loadUser(String loginName) {
        List<User> users = dao.findUsersByLoginName(loginName);
        if (users.size() == 0) {
            return null;
        }
        return users.get(0);
    }

    public void storeUser(User user) {
        assertCanManageUser(user, "storeUser");
        user.clearNonPersistentRoles();
        dao.storeUser(user);
    }

    /**
     * targeted update used by the ldap authentication provider, deliberately does not
     * go through storeUser() so that space roles, password and metadata stay untouched
     */
    public int updateUserProfileFromLdap(long userId, String name, String email) {
        if (name == null && email == null) {
            return 0;
        }
        return dao.updateUserProfileFromLdap(userId, name, email);
    }

    public void storeUser(User user, String password, boolean sendNotifications) {
        if (password == null) {
            password = generatePassword();
        } else {
            // setting a password is an administrative act, it must not be possible
            // from an ordinary profile edit
            assertSuperUser("storeUser.password");
        }
        user.setPassword(encodeClearText(password));
        storeUser(user);
        if (user.getId() > 0) {
            // an administrative password reset invalidates every remember me ticket
            dao.removeRememberMeTokensForUser(user.getId());
        }
        if(sendNotifications) {
            mailSender.sendUserPassword(user, password);
        }
    }

    public void updateUserPasswordHash(long userId, String passwordHash) {
        dao.updateUserPasswordHash(userId, passwordHash);
    }

    public void removeUser(User user) {
        assertSuperUser("removeUser");
        for(ItemUser iu : dao.findItemUsersByUser(user)) {
            dao.removeItemUser(iu);
        }
        // the user is referenced from group_members (many-to-many, maintained from
        // the group side) and from remember_me_tokens, neither is cleaned by the
        // delete cascade, so remove those rows first or the groups keep showing a
        // user that no longer exists
        int groupRows = dao.bulkUpdateDeleteGroupMembersForUser(user);
        if (groupRows > 0) {
            logger.info("removed " + groupRows + " group membership row(s) of deleted user " + user.getLoginName());
        }
        dao.removeRememberMeTokensForUser(user.getId());
        dao.removeUser(user);
    }

    public List<User> findAllUsers() {
        return dao.findAllUsers();
    }

    public List<User> findUsersWhereIdIn(List<Long> ids) {
        return dao.findUsersWhereIdIn(ids);
    }

    public List<User> findUsersMatching(String searchText, String searchOn) {
        return dao.findUsersMatching(searchText, searchOn);
    }

    public List<User> findUsersForSpace(long spaceId) {
        return dao.findUsersForSpace(spaceId);
    }

    public List<UserSpaceRole> findUserRolesForSpace(long spaceId) {
        return dao.findUserRolesForSpace(spaceId);
    }

    public Map<Long, List<UserSpaceRole>> loadUserRolesMapForSpace(long spaceId) {
        List<UserSpaceRole> list = dao.findUserRolesForSpace(spaceId);
        Map<Long, List<UserSpaceRole>> map = new LinkedHashMap<Long, List<UserSpaceRole>>();
        for(UserSpaceRole usr : list) {
            long userId = usr.getUser().getId();
            List<UserSpaceRole> value = map.get(userId);
            if(value == null) {
                value = new ArrayList<UserSpaceRole>();
                map.put(userId, value);
            }
            value.add(usr);
        }
        return map;
    }

    public Map<Long, List<UserSpaceRole>> loadSpaceRolesMapForUser(long userId) {
        List<UserSpaceRole> list = dao.findSpaceRolesForUser(userId);
        Map<Long, List<UserSpaceRole>> map = new LinkedHashMap<Long, List<UserSpaceRole>>();
        for(UserSpaceRole usr : list) {
            long spaceId = usr.getSpace() == null ? 0 : usr.getSpace().getId();
            List<UserSpaceRole> value = map.get(spaceId);
            if(value == null) {
                value = new ArrayList<UserSpaceRole>();
                map.put(spaceId, value);
            }
            value.add(usr);
        }
        return map;
    }

    public List<User> findUsersWithRoleForSpace(long spaceId, String roleKey) {
        return dao.findUsersWithRoleForSpace(spaceId, roleKey);
    }

    public List<User> findUsersForUser(User user) {
        Set<Space> spaces = user.getSpaces();
        if(spaces.size() == 0) {
            // this will happen when a user has no spaces allocated
            return Collections.emptyList();
        }
        // must be a better way to make this unique?
        List<User> users = dao.findUsersForSpaceSet(spaces);
        Set<User> userSet = new LinkedHashSet<User>(users);
        return new ArrayList<User>(userSet);
    }

    public List<User> findUsersNotFullyAllocatedToSpace(long spaceId) {
        // trying to reduce database hits and lazy loading as far as possible
        List<User> notAtAllAllocated = dao.findUsersNotAllocatedToSpace(spaceId);
        List<UserSpaceRole> usrs = dao.findUserRolesForSpace(spaceId);
        List<User> notFullyAllocated = new ArrayList<User>(notAtAllAllocated);
        if(usrs.size() == 0) {
            return notFullyAllocated;
        }
        Space space = usrs.get(0).getSpace();
        Set<UserSpaceRole> allocated = new HashSet(usrs);
        Set<String> roleKeys = new HashSet(space.getMetadata().getAllRoleKeys());
        Set<User> processed = new HashSet<User>(usrs.size());
        Set<User> superUsers = new HashSet(dao.findSuperUsers());
        for(UserSpaceRole usr : usrs) {
            User user = usr.getUser();
            if(processed.contains(user)) {
                continue;
            }
            processed.add(user);
            // not using the user object as it is db intensive
            boolean isSuperUser = superUsers.contains(user);
            for(String roleKey : roleKeys) {
                if(isSuperUser && Role.isAdmin(roleKey)) {
                    continue;
                }
                UserSpaceRole temp = new UserSpaceRole(user, space, roleKey);
                if(!allocated.contains(temp)) {
                    notFullyAllocated.add(user);
                    break;
                }
            }
        }
        Collections.sort(notFullyAllocated);
        return notFullyAllocated;
    }

    public int loadCountOfHistoryInvolvingUser(User user) {
        return dao.loadCountOfHistoryInvolvingUser(user);
    }

    //==========================================================================

    public CountsHolder loadCountsForUser(User user) {
        return dao.loadCountsForUser(user);
    }

    public Counts loadCountsForUserSpace(User user, Space space) {
        return dao.loadCountsForUserSpace(user, space);
    }

    //==========================================================================

    public void storeUserSpaceRole(User user, Space space, String roleKey) {
        user.addSpaceWithRole(space, roleKey);
        storeUser(user);
    }

    public void removeUserSpaceRole(UserSpaceRole userSpaceRole) {
        if (userSpaceRole == null) {
            return;
        }
        if (userSpaceRole.isFromGroup()) {
            // inherited grants belong to the group: one-off deletion would only be
            // undone (or half undone) by the next group sync, so refuse it here
            logger.warn("refusing to remove user_space_role id=" + userSpaceRole.getId()
                    + " (" + userSpaceRole.getRoleKey() + ") because it is inherited from user group '"
                    + (userSpaceRole.getGroup() == null ? "?" : userSpaceRole.getGroup().getName()) + "'");
            return;
        }
        User user = userSpaceRole.getUser();
        if (user != null) {
            // remove exactly this row from the in-memory collection: UserSpaceRole
            // equals() only compares user+space+roleKey, so a plain remove() could
            // drop a different row (e.g. one inherited from a group) while the
            // database row we delete below is the manually granted one
            java.util.Iterator<UserSpaceRole> it = user.getUserSpaceRoles().iterator();
            while (it.hasNext()) {
                if (it.next().getId() == userSpaceRole.getId()) {
                    it.remove();
                    break;
                }
            }
        }
        // bulk delete: a plain delete() conflicts with User.userSpaceRoles (cascade=all)
        dao.deleteUserSpaceRoleById(userSpaceRole.getId());
    }

    public UserSpaceRole loadUserSpaceRole(long id) {
        return dao.loadUserSpaceRole(id);
    }

    //======================== user groups ==================================

    public void storeUserGroup(UserGroup userGroup) {
        assertSuperUser("storeUserGroup");
        UserGroup merged = dao.storeUserGroup(userGroup);
        if (userGroup.getId() == 0 && merged != null) {
            userGroup.setId(merged.getId());
        }
        int changed = syncUserGroup(userGroup);
        logger.info("user group '" + userGroup.getName() + "' id=" + userGroup.getId()
                + " stored, member-space-role rows changed = " + changed);
    }

    public UserGroup loadUserGroup(long id) {
        return dao.loadUserGroup(id);
    }

    public void removeUserGroup(UserGroup userGroup) {
        assertSuperUser("removeUserGroup");
        // remove the roles this group generated before dropping the group itself
        for (UserSpaceRole usr : dao.findUserSpaceRolesByGroup(userGroup.getId())) {
            dao.deleteUserSpaceRoleById(usr.getId());
        }
        dao.removeUserGroup(userGroup);
    }

    public List<UserGroup> findAllUserGroups() {
        return dao.findAllUserGroups();
    }

    //-------------------------------------------------------------------------
    // the wicket pages hold on to a serialized group object across requests,
    // which is detached and ages quickly. every screen action therefore goes
    // through one of the small service methods below: they reload the group by
    // id, apply exactly one change, persist, flush and re-sync the inherited
    // roles. no stale object ever reaches hibernate.
    //
    // every one of these methods is a write path for access rights, so each
    // starts with assertSuperUser(). the admin screens also guard their
    // constructors, but a url alone must never be enough.
    //-------------------------------------------------------------------------

    /**
     * only a super user may change user groups: a group carries space roles, so
     * whoever can edit a group can grant himself ADMIN on any space
     */
    private void assertSuperUser(String operation) {
        User current = currentUser();
        if (current == null || !current.isSuperUser()) {
            logger.warn("blocked operation '" + operation + "' for "
                    + (current == null ? "an unknown principal" : "user " + current.getLoginName()));
            throw new SecurityException("only a super user may perform this operation");
        }
    }

    /**
     * the calling principal, or null when there is no wicket session bound to
     * this thread (startup, background tasks, tests)
     */
    private User currentUser() {
        try {
            return info.jtrac.wicket.JtracSession.get().getUser();
        } catch (Exception e) {
            // no wicket session bound to this thread
            return null;
        }
    }

    /**
     * user records may be created and maintained by the super user, by a space
     * administrator (only for users that already share one of his spaces) and by
     * a user editing his own profile. everything else is rejected, and setting a
     * password is checked separately as a super user only operation
     */
    private void assertCanManageUser(User target, String operation) {
        User current = currentUser();
        if (current == null) {
            logger.warn("blocked user write '" + operation + "' - no session");
            throw new SecurityException("not authenticated");
        }
        if (current.isSuperUser()) {
            return;
        }
        if (target != null && target.getId() > 0 && target.getId() == current.getId()) {
            // own profile
            return;
        }
        if (isSpaceAdmin(current)) {
            if (target == null || target.getId() == 0 || sharesManagedSpace(current, target)) {
                return;
            }
        }
        logger.warn("blocked user write '" + operation + "' by " + current.getLoginName());
        throw new SecurityException("not allowed to manage this user");
    }

    /**
     * spaces may be edited by the super user or by an administrator of that very
     * space, never by somebody who has no role in it
     */
    private void assertCanManageSpace(Space space, String operation) {
        User current = currentUser();
        if (current == null) {
            logger.warn("blocked space write '" + operation + "' - no session");
            throw new SecurityException("not authenticated");
        }
        if (current.isSuperUser()) {
            return;
        }
        if (space != null && space.getId() > 0 && current.isAdminForSpace(space.getId())) {
            return;
        }
        logger.warn("blocked space write '" + operation + "' by " + current.getLoginName());
        throw new SecurityException("not allowed to manage this space");
    }

    private boolean isSpaceAdmin(User user) {
        return user.getSpacesWhereRoleIsAdmin() != null && user.getSpacesWhereRoleIsAdmin().size() > 0;
    }

    private boolean sharesManagedSpace(User current, User target) {
        for (Space space : current.getSpacesWhereRoleIsAdmin()) {
            for (UserSpaceRole role : dao.findUserRolesForSpace(space.getId())) {
                if (role.getUser().getId() == target.getId()) {
                    return true;
                }
            }
        }
        return false;
    }

    public long storeNewUserGroup(String name, String description, String ldapGroupName, boolean active) {
        return storeNewUserGroup(name, description, ldapGroupName, active, new ArrayList<String>());
    }

    public long storeNewUserGroup(String name, String description, String ldapGroupName, boolean active,
            List<String> spaceRoleKeys) {
        assertSuperUser("storeNewUserGroup");
        UserGroup group = new UserGroup();
        group.setName(name);
        group.setDescription(description);
        group.setLdapGroupName(ldapGroupName);
        group.setActive(active);
        for (String token : spaceRoleKeys) {
            int pos = token == null ? -1 : token.indexOf(':');
            if (pos <= 0) {
                continue;
            }
            try {
                long spaceId = Long.parseLong(token.substring(0, pos));
                Space space = dao.loadSpace(spaceId);
                if (space != null) {
                    group.addSpaceRole(space, token.substring(pos + 1));
                }
            } catch (NumberFormatException e) {
                logger.warn("ignoring malformed space:role token '" + token + "'");
            }
        }
        // merge() returns the managed copy, the instance created here keeps id 0
        UserGroup merged = dao.storeUserGroup(group);
        return merged == null ? 0 : merged.getId();
    }

    public void updateUserGroup(long groupId, String name, String description, String ldapGroupName, boolean active) {
        assertSuperUser("updateUserGroup");
        UserGroup group = dao.loadUserGroup(groupId);
        if (group == null) {
            return;
        }
        group.setName(name);
        group.setDescription(description);
        group.setLdapGroupName(ldapGroupName);
        group.setActive(active);
        dao.storeUserGroup(group);
        syncUserGroup(group);
    }

    public void storeUserGroupMember(long groupId, long userId) {
        assertSuperUser("storeUserGroupMember");
        UserGroup group = dao.loadUserGroup(groupId);
        if (group == null) {
            return;
        }
        User user = dao.loadUser(userId);
        if (user == null) {
            return;
        }
        group.addMember(user);
        dao.storeUserGroup(group);
        syncUserGroup(group);
    }

    public void removeUserGroupMember(long groupId, long userId) {
        assertSuperUser("removeUserGroupMember");
        UserGroup group = dao.loadUserGroup(groupId);
        if (group == null) {
            return;
        }
        group.removeMember(userId);
        dao.storeUserGroup(group);
        syncUserGroup(group);
    }

    public void storeUserGroupSpaceRoles(long groupId, long spaceId, List<String> roleKeys) {
        assertSuperUser("storeUserGroupSpaceRoles");
        UserGroup group = dao.loadUserGroup(groupId);
        Space space = dao.loadSpace(spaceId);
        if (group == null || space == null) {
            return;
        }
        // only roles the space itself declares may be inherited, otherwise a typo
        // (or a crafted request) would write a row that grants nothing but looks
        // like a grant in the admin screens
        List<String> validRoles = space.getMetadata() == null
                ? new ArrayList<String>()
                : new ArrayList<String>(space.getMetadata().getAllRoleKeys());
        for (String roleKey : roleKeys) {
            if (roleKey == null || !validRoles.contains(roleKey)) {
                logger.warn("ignoring unknown role '" + roleKey + "' for space id=" + spaceId);
                continue;
            }
            group.addSpaceRole(space, roleKey);
        }
        dao.storeUserGroup(group);
        syncUserGroup(group);
    }

    public void removeUserGroupSpaceRole(long groupId, long spaceId, String roleKey) {
        assertSuperUser("removeUserGroupSpaceRole");
        UserGroup group = dao.loadUserGroup(groupId);
        if (group == null) {
            return;
        }
        GroupSpaceRole found = null;
        for (GroupSpaceRole gsr : group.getSpaceRoles()) {
            if (gsr.matches(spaceId, roleKey)) {
                found = gsr;
                break;
            }
        }
        if (found == null) {
            return;
        }
        group.getSpaceRoles().remove(found);
        // the collection is mapped cascade="all-delete-orphan", so dropping the
        // row from the set and flushing is the correct way: doing a database
        // delete by hand as well makes hibernate try to delete the same row again
        // on flush (StaleStateException, "row count expected 1 actual 0")
        dao.storeUserGroup(group);
        syncUserGroup(group);
    }

    public List<UserGroup> findUserGroupsForUser(long userId) {
        return dao.findUserGroupsForUser(userId);
    }

    /**
     * Brings the user_space_roles rows that were generated by this group in
     * line with the current member list and the current (space, role) mappings.
     * Roles granted by hand (group is null) are never touched, and a role the
     * user already holds manually is not duplicated.
     *
     * @return number of rows added or removed, for the UI feedback message
     */
    public int syncUserGroup(UserGroup userGroup) {
        if (userGroup == null || userGroup.getId() == 0) {
            return 0;
        }
        UserGroup group = dao.loadUserGroup(userGroup.getId());
        if (group == null) {
            return 0;
        }
        List<User> members = dao.findUsersForGroup(group.getId());
        // a switched-off group grants nothing, members keep only manual roles
        List<GroupSpaceRole> wanted = group.isActive()
                ? group.getSpaceRolesSorted()
                : new ArrayList<GroupSpaceRole>();
        List<UserSpaceRole> existing = dao.findUserSpaceRolesByGroup(group.getId());

        // pass 1: drop the rows this group created that no longer match, and keep
        // the keys that survive so that pass 2 does not have to look at stale
        // in memory collections (a user object fetched here has its role
        // collection lazily loaded, it must not drive the decision)
        Set<String> kept = new HashSet<String>();
        int removed = 0;
        for (UserSpaceRole usr : existing) {
            boolean keep = false;
            if (usr.getUser() != null && usr.getSpace() != null) {
                for (User member : members) {
                    if (member.getId() == usr.getUser().getId()) {
                        keep = true;
                        break;
                    }
                }
            }
            if (keep) {
                keep = false;
                for (GroupSpaceRole gsr : wanted) {
                    if (gsr.matches(usr.getSpace().getId(), usr.getRoleKey())) {
                        keep = true;
                        break;
                    }
                }
            }
            if (keep) {
                kept.add(key(usr.getUser().getId(), usr.getSpace().getId(), usr.getRoleKey()));
            } else {
                dao.deleteUserSpaceRoleById(usr.getId());
                removed++;
            }
        }

        // pass 2: give every member every wanted role, reading the user's roles
        // fresh from the database so a manual grant is never duplicated and a
        // row just deleted above can be created again
        int added = 0;
        for (User member : members) {
            List<UserSpaceRole> current = dao.findSpaceRolesForUser(member.getId());
            for (GroupSpaceRole gsr : wanted) {
                long spaceId = gsr.getSpace().getId();
                if (kept.contains(key(member.getId(), spaceId, gsr.getRoleKey()))) {
                    continue;
                }
                boolean exists = false;
                for (UserSpaceRole usr : current) {
                    Space s = usr.getSpace();
                    if (s != null && s.getId() == spaceId && gsr.getRoleKey().equals(usr.getRoleKey())) {
                        // a row granted by hand (no group) is respected, a row from
                        // another group is not: that other group can be switched off
                        // at any time and would then take this role away with it
                        long owner = usr.getGroup() == null ? 0L : usr.getGroup().getId();
                        if (owner == 0L || owner == group.getId()) {
                            exists = true;
                            break;
                        }
                    }
                }
                if (!exists) {
                    UserSpaceRole usr = new UserSpaceRole(member, gsr.getSpace(), gsr.getRoleKey());
                    usr.setGroup(group);
                    // the user side collection is mapped inverse, so the row has to be
                    // written from the owning side (user_space_roles itself)
                    dao.storeUserSpaceRole(usr);
                    added++;
                }
            }
        }
        logger.info("sync group id=" + group.getId() + " name=" + group.getName()
                + " active=" + group.isActive() + " members=" + members.size()
                + " wantedRoles=" + wanted.size() + " existingRows=" + existing.size()
                + " removed=" + removed + " added=" + added);
        return added + removed;
    }

    private static String key(long userId, long spaceId, String roleKey) {
        return userId + "/" + spaceId + "/" + roleKey;
    }

    //==========================================================================

    public Space loadSpace(long id) {
        return dao.loadSpace(id);
    }

    public Space loadSpace(String prefixCode) {
        List<Space> spaces = dao.findSpacesByPrefixCode(prefixCode);
        if (spaces.size() == 0) {
            return null;
        }
        return spaces.get(0);
    }

    public void storeSpace(Space space) {
        assertCanManageSpace(space, "storeSpace");
        boolean newSpace = space.getId() == 0;
        dao.storeSpace(space);
        if(newSpace) {
            SpaceSequence ss = new SpaceSequence();
            ss.setNextSeqNum(1);
            ss.setId(space.getId());
            dao.storeSpaceSequence(ss);
        }
    }

    public List<Space> findAllSpaces() {
        return dao.findAllSpaces();
    }

    public List<Space> findSpacesWhereIdIn(List<Long> ids) {
        return dao.findSpacesWhereIdIn(ids);
    }

    public List<Space> findSpacesWhereGuestAllowed() {
        return dao.findSpacesWhereGuestAllowed();
    }

    public List<Space> findSpacesNotFullyAllocatedToUser(long userId) {
        // trying to reduce database hits and lazy loading as far as possible
        List<Space> notAtAllAllocated = dao.findSpacesNotAllocatedToUser(userId);
        List<UserSpaceRole> usrs = dao.findSpaceRolesForUser(userId);
        List<Space> notFullyAllocated = new ArrayList(notAtAllAllocated);
        if(usrs.size() == 0) {
            return notFullyAllocated;
        }
        Set<UserSpaceRole> allocated = new HashSet(usrs);
        Set<Space> processed = new HashSet<Space>(usrs.size());
        User user = usrs.get(0).getUser();
        boolean isSuperUser = user.isSuperUser();
        for(UserSpaceRole usr : usrs) {
            Space space = usr.getSpace();
            if(space == null || processed.contains(space)) {
                continue;
            }
            processed.add(space);
            for(String roleKey : space.getMetadata().getAllRoleKeys()) {
                if(isSuperUser && Role.isAdmin(roleKey)) {
                    continue;
                }
                UserSpaceRole temp = new UserSpaceRole(user, space, roleKey);
                if(!allocated.contains(temp)) {
                    notFullyAllocated.add(space);
                    break;
                }
            }
        }
        Collections.sort(notFullyAllocated);
        return notFullyAllocated;
    }

    public void removeSpace(Space space) {
        assertSuperUser("removeSpace");
        logger.info("proceeding to delete space: " + space);
        dao.bulkUpdateDeleteSpaceRole(space, null);
        // group_space_roles is not an entity, so nothing cascades: the (group,
        // space, role) rows have to go, or the groups keep a dangling space
        int groupRoles = dao.bulkUpdateDeleteGroupSpaceRolesForSpace(space);
        if (groupRoles > 0) {
            logger.info("removed " + groupRoles + " user group space role row(s) of deleted space");
        }
        dao.bulkUpdateDeleteItemsForSpace(space);
        dao.removeSpace(space);
        logger.info("successfully deleted space");
    }

    //==========================================================================

    public void storeMetadata(Metadata metadata) {
        dao.storeMetadata(metadata);
    }

    public Metadata loadMetadata(long id) {
        return dao.loadMetadata(id);
    }

    //==========================================================================
    // "remember me" tickets
    //==========================================================================

    /** how long a remember me ticket stays valid, 30 days */
    private static final long REMEMBER_ME_VALIDITY_MILLIS = 30L * 24L * 60L * 60L * 1000L;

    /**
     * creates a ticket for the given login name and returns the raw token, which
     * is what the browser cookie gets. only the sha-256 of the token is stored,
     * so the value the database holds cannot be used to log in.
     */
    public String storeRememberMeToken(String loginName) {
        if (loginName == null || loginName.trim().length() == 0) {
            return null;
        }
        User user = loadUser(loginName.trim());
        if (user == null) {
            return null;
        }
        // housekeeping, cheap and keeps the table from growing forever
        dao.bulkUpdateDeleteExpiredRememberMeTokens(new Date());
        String rawToken = randomToken();
        dao.storeRememberMeToken(user.getId(), sha256Hex(rawToken),
                new Date(System.currentTimeMillis() + REMEMBER_ME_VALIDITY_MILLIS));
        return rawToken;
    }

    public User loadUserForRememberMeToken(String rawToken) {
        if (rawToken == null || rawToken.trim().length() == 0) {
            return null;
        }
        long userId = dao.loadRememberMeTokenUserId(sha256Hex(rawToken.trim()));
        if (userId <= 0) {
            return null;
        }
        User user = dao.loadUser(userId);
        if (user == null || user.isLocked()) {
            dao.removeRememberMeToken(sha256Hex(rawToken.trim()));
            return null;
        }
        return user;
    }

    public void removeRememberMeToken(String rawToken) {
        if (rawToken == null || rawToken.trim().length() == 0) {
            return;
        }
        dao.removeRememberMeToken(sha256Hex(rawToken.trim()));
    }

    public void removeRememberMeTokensForUser(String loginName) {
        if (loginName == null || loginName.trim().length() == 0) {
            return;
        }
        User user = loadUser(loginName.trim());
        if (user != null) {
            dao.removeRememberMeTokensForUser(user.getId());
        }
    }

    private static String randomToken() {
        byte[] bytes = new byte[32];
        new SecureRandom().nextBytes(bytes);
        return SaltedSha256PasswordEncoder.toHex(bytes);
    }

    private static String sha256Hex(String value) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            digest.reset();
            digest.update(value.getBytes("UTF-8"));
            return SaltedSha256PasswordEncoder.toHex(digest.digest());
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 not available", e);
        } catch (java.io.UnsupportedEncodingException e) {
            throw new IllegalStateException("UTF-8 not available", e);
        }
    }

    //==========================================================================

    public Map<String, String> loadAllConfig() {
        List<Config> list = dao.findAllConfig();
        Map<String, String> allConfig = new HashMap<String, String>(list.size());
        for (Config c : list) {
            allConfig.put(c.getParam(), c.getValue());
        }
        return allConfig;
    }

    // TODO must be some nice generic way to do this
    public void storeConfig(Config config) {
        assertSuperUser("storeConfig");
        dao.storeConfig(config);
        if(config.isMailConfig()) {
            initMailSender(loadAllConfig());
        } else if(config.isLocaleConfig()) {
            initDefaultLocale(config.getValue());
        } else if(config.isAttachmentConfig()) {
            initAttachmentMaxSize(config.getValue());
        } else if(config.isSessionTimeoutConfig()) {
            initSessionTimeout(config.getValue());
        }
    }

    public String loadConfig(String param) {
        Config config = dao.loadConfig(param);
        if (config == null) {
            return null;
        }
        String value = config.getValue();
        if (value == null || value.trim().equals("")) {
            return null;
        }
        return value;
    }

    public String loadConfig(String param, String defaultValue) {
		String val = loadConfig(param);
        if (val == null) {
            return defaultValue;
        } else {
			return val;
		}
    }

    //========================================================

    public void rebuildIndexes(BatchInfo batchInfo) {
        File file = new File(jtracHome + "/indexes");
        for (File f : file.listFiles()) {
            logger.debug("deleting file: " + f);
            f.delete();
        }
        logger.info("existing index files deleted successfully");
        int totalSize = dao.loadCountOfAllItems();
        batchInfo.setTotalSize(totalSize);
        logger.info("total items to index: " + totalSize);
        int firstResult = 0;
        long lastFetchedId = 0;
        while(true) {
            logger.info("processing batch starting from: " + firstResult + ", current: " + batchInfo.getCurrentPosition());
            List<Item> items = dao.findAllItems(firstResult, batchInfo.getBatchSize());
            for (Item item : items) {

            	indexer.index(item);

                // currently history is indexed separately from item
                // not sure if this is a good thing, maybe it gives
                // more flexibility e.g. fine-grained search results

                int historyCount = 0;
                for(History history : item.getHistory()) {
                    indexer.index(history);
                    historyCount++;
                }
                if(logger.isDebugEnabled()) {
                    logger.debug("indexed item: " + item.getId()
                            + " : " + item.getRefId() + ", history: " + historyCount);
                }
                batchInfo.incrementPosition();
                lastFetchedId = item.getId();
            }
            if(logger.isDebugEnabled()) {
              logger.debug("size of current batch: " + items.size());
              logger.debug("last fetched Id: " + lastFetchedId);
            }
            firstResult += batchInfo.getBatchSize();
            if(logger.isDebugEnabled()) {
                logger.debug("setting firstResult to: " + firstResult);
            }
            if(batchInfo.isComplete()) {
                logger.info("batch completed at position: " + batchInfo.getCurrentPosition());
                break;
            }
        }

    }

    public boolean validateTextSearchQuery(String text) {
        return indexSearcher.validateQuery(text);
    }

    //==========================================================================

    public void executeHourlyTask() {
        logger.debug("hourly task called");
    }

    /* configured to be called every five minutes */
    public void executePollingTask() {
        logger.debug("polling task called");
    }

    //==========================================================================

    public String getReleaseVersion() {
        return releaseVersion;
    }

    public String getReleaseTimestamp() {
        return releaseTimestamp;
    }

    //==========================================================================
	//
    @Override
    public List<StoredSearch>  loadAllStoredSearch() {

        return dao.findAllStoredSearch();
    }

    @Override
    public void storeStoredSearch(StoredSearch storedSearch) {
        dao.storeStoredSearch(storedSearch);
    }

    @Override
    public void removeStoredSearch(Long id) {
        StoredSearch storedSearchToDel = dao.loadStoredSearch(id);
        dao.removeStoredSearch(storedSearchToDel);
    }

	@Override
	public void sendWikiPageUpdated (User userMadeChange, User userToSendTo, String pageName, String viewUrl, String diffUrl) {
		mailSender.sendWikiPageUpdated(userMadeChange, userToSendTo, pageName, viewUrl, diffUrl);
    }
}
