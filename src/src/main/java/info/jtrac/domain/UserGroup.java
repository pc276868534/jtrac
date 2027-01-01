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

package info.jtrac.domain;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * A "user group" is an administrative convenience: it bundles a set of users
 * and a set of (space, role) pairs. When a user is placed into a group, the
 * space roles defined for that group are materialized as ordinary
 * UserSpaceRole rows (tagged with the group they came from), so the rest of
 * the application - which only knows about UserSpaceRole - needs no change at
 * all and permissions keep working exactly as before.
 *
 * Rows created by a group carry a non-null group reference, which is what makes
 * it possible to remove exactly those rows again when a user leaves the group.
 * Manually granted roles (group == null) are never touched by group syncing.
 *
 * The optional ldapGroupName is reserved for the second phase, where group
 * membership can be driven by an LDAP/AD group instead of being maintained by
 * hand. It is stored but not consulted unless LDAP syncing is switched on.
 */
public class UserGroup implements Serializable {
    
    private long id;
    private int version;
    private String name;
    private String description;
    private String ldapGroupName;
    private boolean active = true;
    private Set<User> members = new LinkedHashSet<User>();
    private Set<GroupSpaceRole> spaceRoles = new LinkedHashSet<GroupSpaceRole>();
    
    public UserGroup() {
        // zero arg constructor
    }
    
    //=========== members =====================================
    
    public void addMember(User user) {
        if (user == null) {
            return;
        }
        for (User u : members) {
            if (u.getId() == user.getId()) {
                return;
            }
        }
        members.add(user);
    }
    
    public void removeMember(long userId) {
        List<User> toRemove = new ArrayList<User>();
        for (User u : members) {
            if (u.getId() == userId) {
                toRemove.add(u);
            }
        }
        members.removeAll(toRemove);
    }
    
    public boolean containsMember(long userId) {
        for (User u : members) {
            if (u.getId() == userId) {
                return true;
            }
        }
        return false;
    }
    
    /**
     * users sorted by name, used for display
     */
    public List<User> getMembersSorted() {
        List<User> list = new ArrayList<User>(members);
        java.util.Collections.sort(list, new java.util.Comparator<User>() {
            public int compare(User a, User b) {
                String na = a.getName() == null ? "" : a.getName();
                String nb = b.getName() == null ? "" : b.getName();
                return na.compareToIgnoreCase(nb);
            }
        });
        return list;
    }
    
    //=========== space roles =================================
    
    public void addSpaceRole(Space space, String roleKey) {
        if (space == null || roleKey == null) {
            return;
        }
        for (GroupSpaceRole gsr : spaceRoles) {
            if (gsr.matches(space.getId(), roleKey)) {
                return;
            }
        }
        spaceRoles.add(new GroupSpaceRole(this, space, roleKey));
    }
    
    public void removeSpaceRole(long spaceId, String roleKey) {
        Iterator<GroupSpaceRole> it = spaceRoles.iterator();
        while (it.hasNext()) {
            GroupSpaceRole gsr = it.next();
            if (gsr.matches(spaceId, roleKey)) {
                it.remove();
            }
        }
    }
    
    public List<GroupSpaceRole> getSpaceRolesSorted() {
        List<GroupSpaceRole> list = new ArrayList<GroupSpaceRole>(spaceRoles);
        java.util.Collections.sort(list, new java.util.Comparator<GroupSpaceRole>() {
            public int compare(GroupSpaceRole a, GroupSpaceRole b) {
                int i = a.getSpace().getName().compareToIgnoreCase(b.getSpace().getName());
                if (i != 0) {
                    return i;
                }
                return a.getRoleKey().compareTo(b.getRoleKey());
            }
        });
        return list;
    }
    
    //=========== accessors ==================================
    
    public long getId() {
        return id;
    }
    
    public void setId(long id) {
        this.id = id;
    }
    
    public int getVersion() {
        return version;
    }
    
    public void setVersion(int version) {
        this.version = version;
    }
    
    public String getName() {
        return name;
    }
    
    public void setName(String name) {
        this.name = name;
    }
    
    public String getDescription() {
        return description;
    }
    
    public void setDescription(String description) {
        this.description = description;
    }
    
    public String getLdapGroupName() {
        return ldapGroupName;
    }

    /**
     * one JTrac group may be bound to more than one LDAP/AD group, the field
     * holds a comma (or semicolon) separated list; this helper returns the
     * individual names so the future LDAP sync does not have to parse the raw
     * field itself
     */
    public List<String> getLdapGroupNames() {
        List<String> names = new ArrayList<String>();
        if (ldapGroupName == null) {
            return names;
        }
        for (String part : ldapGroupName.split("[,;]")) {
            String name = part.trim();
            if (name.length() > 0) {
                names.add(name);
            }
        }
        return names;
    }
    
    public void setLdapGroupName(String ldapGroupName) {
        this.ldapGroupName = ldapGroupName;
    }
    
    public boolean isActive() {
        return active;
    }
    
    public void setActive(boolean active) {
        this.active = active;
    }
    
    public Set<User> getMembers() {
        return members;
    }
    
    public void setMembers(Set<User> members) {
        this.members = members;
    }
    
    public Set<GroupSpaceRole> getSpaceRoles() {
        return spaceRoles;
    }
    
    public void setSpaceRoles(Set<GroupSpaceRole> spaceRoles) {
        this.spaceRoles = spaceRoles;
    }
    
    @Override
    public String toString() {
        return name;
    }
    
}
