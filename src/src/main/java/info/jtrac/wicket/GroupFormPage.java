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

package info.jtrac.wicket;

import info.jtrac.domain.GroupSpaceRole;
import info.jtrac.domain.Space;
import info.jtrac.domain.User;
import info.jtrac.domain.UserGroup;

import java.util.ArrayList;
import java.util.List;

import org.apache.wicket.ajax.AjaxRequestTarget;
import org.apache.wicket.ajax.form.AjaxFormComponentUpdatingBehavior;
import org.apache.wicket.behavior.SimpleAttributeModifier;
import org.apache.wicket.markup.html.basic.Label;
import org.apache.wicket.markup.html.form.Button;
import org.apache.wicket.markup.html.form.CheckBox;
import org.apache.wicket.markup.html.form.DropDownChoice;
import org.apache.wicket.markup.html.form.Form;
import org.apache.wicket.markup.html.form.IChoiceRenderer;
import org.apache.wicket.markup.html.form.TextField;
import org.apache.wicket.markup.html.link.Link;
import org.apache.wicket.markup.html.list.ListItem;
import org.apache.wicket.markup.html.list.ListView;
import org.apache.wicket.markup.html.panel.FeedbackPanel;
import org.apache.wicket.model.AbstractReadOnlyModel;
import org.apache.wicket.model.PropertyModel;

/**
 * create / edit a user group: name, optional LDAP group name, members and the
 * (space, role) pairs that members of this group inherit.
 *
 * The page object survives between requests and its UserGroup instance becomes
 * detached as soon as the request that loaded it finishes, so this screen never
 * writes that instance back. every button calls a small service method with the
 * group id instead, which reloads the group, applies one change and re-syncs the
 * inherited roles. the instance held here is only used to render the screen.
 */
public class GroupFormPage extends BasePage {

    private long groupId;
    private UserGroup group;

    private String name;
    private String description;
    private String ldapGroupName;
    private boolean active = true;

    private User selectedMember;
    private Space selectedSpace;

    private RoleAllocatePanel roleAllocatePanel;
    private Button addRolesButton;

    public GroupFormPage() {
        this(0);
    }

    public GroupFormPage(long groupId) {
        // hiding the menu entry is not authorization: the page url can be typed
        if (!getPrincipal().isSuperUser()) {
            throw new org.apache.wicket.RestartResponseAtInterceptPageException(ErrorPage.class);
        }
        setVersioned(false);
        this.groupId = groupId;
        this.group = groupId == 0 ? new UserGroup() : getJtrac().loadUserGroup(groupId);
        if (this.group == null) {
            this.group = new UserGroup();
            this.groupId = 0;
        } else {
            this.name = this.group.getName();
            this.description = this.group.getDescription();
            this.ldapGroupName = this.group.getLdapGroupName();
            this.active = this.group.isActive();
        }
        add(new GroupForm("form"));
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

    public void setLdapGroupName(String ldapGroupName) {
        this.ldapGroupName = ldapGroupName;
    }

    public boolean isActive() {
        return active;
    }

    public void setActive(boolean active) {
        this.active = active;
    }

    public User getSelectedMember() {
        return selectedMember;
    }

    public void setSelectedMember(User selectedMember) {
        this.selectedMember = selectedMember;
    }

    public Space getSelectedSpace() {
        return selectedSpace;
    }

    public void setSelectedSpace(Space selectedSpace) {
        this.selectedSpace = selectedSpace;
    }

    /**
     * re-render this screen from the database after a change
     */
    private void reload() {
        setResponsePage(new GroupFormPage(groupId));
    }

    private class GroupForm extends Form {

        public GroupForm(String id) {

            super(id);

            add(new FeedbackPanel("feedback"));

            TextField nameField = new TextField("name", new PropertyModel(GroupFormPage.this, "name"));
            // user_groups.name is varchar(50) unique, keep the browser from sending more
            nameField.add(new SimpleAttributeModifier("maxlength", "50"));
            add(nameField);
            add(new TextField("description", new PropertyModel(GroupFormPage.this, "description")));
            add(new TextField("ldapGroupName", new PropertyModel(GroupFormPage.this, "ldapGroupName")));
            add(new CheckBox("active", new PropertyModel(GroupFormPage.this, "active")));

            //================ members ==================================

            add(new DropDownChoice("memberChoice",
                    new PropertyModel(GroupFormPage.this, "selectedMember"),
                    new AbstractReadOnlyModel() {
                        public Object getObject() {
                            List<User> list = new ArrayList<User>();
                            for (User u : getJtrac().findAllUsers()) {
                                if (!group.containsMember(u.getId())) {
                                    list.add(u);
                                }
                            }
                            return list;
                        }
                    },
                    new IChoiceRenderer() {
                        public Object getDisplayValue(Object o) {
                            User u = (User) o;
                            return u.getName() + " (" + u.getLoginName() + ")";
                        }

                        public String getIdValue(Object o, int i) {
                            return ((User) o).getId() + "";
                        }
                    }));

            add(new Button("addMember") {
                public void onSubmit() {
                    if (selectedMember == null) {
                        return;
                    }
                    if (groupId == 0) {
                        error(localize("group_form.saveFirst"));
                        return;
                    }
                    long userId = selectedMember.getId();
                    selectedMember = null;
                    getJtrac().storeUserGroupMember(groupId, userId);
                    reload();
                }
            });

            add(new ListView("members", new AbstractReadOnlyModel() {
                public Object getObject() {
                    return group.getMembersSorted();
                }
            }) {
                protected void populateItem(ListItem listItem) {
                    final User user = (User) listItem.getModelObject();
                    if (listItem.getIndex() % 2 == 1) {
                        listItem.add(new SimpleAttributeModifier("class", "alt"));
                    }
                    listItem.add(new Label("name", user.getName()));
                    listItem.add(new Label("loginName", user.getLoginName()));
                    listItem.add(new Link("remove") {
                        public void onClick() {
                            getJtrac().removeUserGroupMember(groupId, user.getId());
                            reload();
                        }
                    });
                }
            });

            //================ space roles ===============================

            DropDownChoice spaceChoice = new DropDownChoice("space",
                    new PropertyModel(GroupFormPage.this, "selectedSpace"),
                    getJtrac().findAllSpaces(),
                    new IChoiceRenderer() {
                        public Object getDisplayValue(Object o) {
                            Space s = (Space) o;
                            return s.getName() + " [" + s.getPrefixCode() + "]";
                        }

                        public String getIdValue(Object o, int i) {
                            return ((Space) o).getId() + "";
                        }
                    });
            spaceChoice.setNullValid(true);
            add(spaceChoice);

            spaceChoice.add(new AjaxFormComponentUpdatingBehavior("onChange") {
                protected void onUpdate(AjaxRequestTarget target) {
                    Space s = (Space) getFormComponent().getConvertedInput();
                    if (s == null) {
                        roleAllocatePanel.setChoices(new ArrayList<String>());
                        addRolesButton.setEnabled(false);
                    } else {
                        Space temp = getJtrac().loadSpace(s.getId());
                        initRoleChoices(temp);
                    }
                    target.addComponent(roleAllocatePanel);
                    target.addComponent(addRolesButton);
                }
            });

            roleAllocatePanel = new RoleAllocatePanel("roleAllocatePanel");
            roleAllocatePanel.setChoices(new ArrayList<String>());
            roleAllocatePanel.setOutputMarkupId(true);
            add(roleAllocatePanel);

            addRolesButton = new Button("addRoles") {
                public void onSubmit() {
                    if (selectedSpace == null) {
                        return;
                    }
                    List<String> roleKeys = roleAllocatePanel.getSelected();
                    if (roleKeys.isEmpty()) {
                        return;
                    }
                    if (groupId == 0) {
                        error(localize("group_form.saveFirst"));
                        return;
                    }
                    long spaceId = selectedSpace.getId();
                    getJtrac().storeUserGroupSpaceRoles(groupId, spaceId, roleKeys);
                    reload();
                }
            };
            addRolesButton.setOutputMarkupId(true);
            addRolesButton.setEnabled(false);
            add(addRolesButton);

            add(new ListView("spaceRoles", new AbstractReadOnlyModel() {
                public Object getObject() {
                    return group.getSpaceRolesSorted();
                }
            }) {
                protected void populateItem(ListItem listItem) {
                    final GroupSpaceRole gsr = (GroupSpaceRole) listItem.getModelObject();
                    if (listItem.getIndex() % 2 == 1) {
                        listItem.add(new SimpleAttributeModifier("class", "alt"));
                    }
                    listItem.add(new Label("space", gsr.getSpace().getName() + " [" + gsr.getSpace().getPrefixCode() + "]"));
                    listItem.add(new Label("roleKey", gsr.getRoleKey()));
                    listItem.add(new Link("remove") {
                        public void onClick() {
                            getJtrac().removeUserGroupSpaceRole(groupId, gsr.getSpace().getId(), gsr.getRoleKey());
                            reload();
                        }
                    });
                }
            });

            //================ save / cancel =============================

            add(new Button("save") {
                public void onSubmit() {
                    String newName = name == null ? null : name.trim();
                    if (newName == null || newName.length() == 0) {
                        error(localize("group_form.nameRequired"));
                        return;
                    }
                    if (groupId == 0) {
                        try {
                            setResponsePage(new GroupFormPage(
                                    getJtrac().storeNewUserGroup(newName, description, ldapGroupName, active)));
                        } catch (Exception e) {
                            error(localize("group_form.saveFailed"));
                        }
                    } else {
                        try {
                            getJtrac().updateUserGroup(groupId, newName, description, ldapGroupName, active);
                            info(localize("group_form.saved"));
                            setResponsePage(new GroupFormPage(groupId));
                        } catch (Exception e) {
                            // most likely the unique group name is already taken
                            error(localize("group_form.saveFailed"));
                        }
                    }
                }
            });

            add(new Link("cancel") {
                public void onClick() {
                    setResponsePage(new GroupListPage());
                }
            });

        }

        private void initRoleChoices(Space space) {
            // every role the space knows can be pre-set here, including GUEST
            // (read only) and ADMIN (space administrator); a group is exactly the
            // place where such a bundle is defined once and inherited by members
            List<String> list = new ArrayList<String>(space.getMetadata().getAllRoleKeys());
            roleAllocatePanel.setChoices(list);
            addRolesButton.setEnabled(true);
        }

    }

}
