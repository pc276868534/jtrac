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

/**
 * A single (space, role) pair belonging to a user group.
 * Kept as its own entity (instead of a comma separated string) so that the
 * database stays readable and the admin UI can delete individual rows.
 */
public class GroupSpaceRole implements Serializable {
    
    private long id;
    private UserGroup group;
    private Space space;
    private String roleKey;
    
    public GroupSpaceRole() {
        // zero arg constructor
    }
    
    public GroupSpaceRole(UserGroup group, Space space, String roleKey) {
        this.group = group;
        this.space = space;
        this.roleKey = roleKey;
    }
    
    public boolean matches(long spaceId, String roleKey) {
        return space != null && space.getId() == spaceId && this.roleKey != null && this.roleKey.equals(roleKey);
    }
    
    /**
     * label used in the admin screens, e.g. "NSE3 - National Switching [NSE3] : ADMIN"
     */
    public String getLabel() {
        if (space == null) {
            return roleKey;
        }
        return space.getName() + " [" + space.getPrefixCode() + "] : " + roleKey;
    }
    
    public long getId() {
        return id;
    }
    
    public void setId(long id) {
        this.id = id;
    }
    
    public UserGroup getGroup() {
        return group;
    }
    
    public void setGroup(UserGroup group) {
        this.group = group;
    }
    
    public Space getSpace() {
        return space;
    }
    
    public void setSpace(Space space) {
        this.space = space;
    }
    
    public String getRoleKey() {
        return roleKey;
    }
    
    public void setRoleKey(String roleKey) {
        this.roleKey = roleKey;
    }
    
    @Override
    public String toString() {
        return getLabel();
    }
    
}
