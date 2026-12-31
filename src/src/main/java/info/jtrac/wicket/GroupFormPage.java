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
import info.jtrac.domain.Role;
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
 * Everything is edited in memory and written to the database when Save is
 * pressed, which keeps the number of database round trips at one per screen.
 */
public class GroupFormPage extends BasePage {

    private long groupId;
    private UserGroup group;

    private User selectedMember;
    private Space selectedSpace;

    private RoleAllocatePanel roleAllocatePanel;
    private Button addRolesButton;
    private ListView roleListView;

    public GroupFormPage() {
        this(0);
    }

    public GroupFormPage(long groupId) {
        setVersioned(false);
        this.groupId = groupId;
        this.group = groupId == 0 ? new UserGroup() : getJtrac().loadUserGroup(groupId);
        if (this.group == null) {
            this.group = new UserGroup();
        }
        add(new GroupForm("form"));
    }

    /**
     * every add / remove is written straight through and the screen is rebuilt
     * from the database, so nothing the user clicks can be lost by navigating
     * away and no hidden page state has to be carried around
     */
    private void persistAndReload() {
        getJtrac().storeUserGroup(group);
        setResponsePage(new GroupFormPage(group.getId()));
    }

    private class GroupForm extends Form {

        public GroupForm(String id) {

            super(id);

            add(new FeedbackPanel("feedback"));

            add(new TextField("name", new PropertyModel(group, "name")));
            add(new TextField("description", new PropertyModel(group, "description")));
            add(new TextField("ldapGroupName", new PropertyModel(group, "ldapGroupName")));
            add(new CheckBox("active", new PropertyModel(group, "active")));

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
                    if (group.getId() == 0) {
                        error(localize("group_form.saveFirst"));
                        return;
                    }
                    group.addMember(selectedMember);
                    selectedMember = null;
                    persistAndReload();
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
                            group.removeMember(user.getId());
                            persistAndReload();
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
                    Space temp = getJtrac().loadSpace(selectedSpace.getId());
                    for (String roleKey : roleKeys) {
                        group.addSpaceRole(temp, roleKey);
                    }
                    roleAllocatePanel.setChoices(new ArrayList<String>());
                    selectedSpace = null;
                    persistAndReload();
                }
            };
            addRolesButton.setOutputMarkupId(true);
            addRolesButton.setEnabled(false);
            add(addRolesButton);

            roleListView = new ListView("spaceRoles", new AbstractReadOnlyModel() {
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
                            group.removeSpaceRole(gsr.getSpace().getId(), gsr.getRoleKey());
                            persistAndReload();
                        }
                    });
                }
            };
            add(roleListView);

            //================ save / cancel =============================

            add(new Button("save") {
                public void onSubmit() {
                    String name = group.getName();
                    if (name == null || name.trim().length() == 0) {
                        error(localize("group_form.nameRequired"));
                        return;
                    }
                    group.setName(name.trim());
                    getJtrac().storeUserGroup(group);
                    info(localize("group_form.saved"));
                    setResponsePage(new GroupFormPage(group.getId()));
                }
            });

            add(new Link("cancel") {
                public void onClick() {
                    setResponsePage(new GroupListPage());
                }
            });

        }

        private void initRoleChoices(Space space) {
            List<String> list = space.getMetadata().getAllRoleKeys();
            list.remove(Role.ROLE_GUEST);
            roleAllocatePanel.setChoices(list);
            addRolesButton.setEnabled(true);
        }

    }

}
