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

import info.jtrac.domain.UserGroup;
import org.apache.wicket.RestartResponseAtInterceptPageException;
import org.apache.wicket.behavior.SimpleAttributeModifier;
import org.apache.wicket.markup.html.basic.Label;
import org.apache.wicket.markup.html.link.Link;
import org.apache.wicket.markup.html.list.ListItem;
import org.apache.wicket.markup.html.list.ListView;
import org.apache.wicket.markup.html.panel.FeedbackPanel;
import org.apache.wicket.model.LoadableDetachableModel;

/**
 * list of user groups, entry point of the group administration screens
 */
public class GroupListPage extends BasePage {

    public GroupListPage() {

        // hiding the menu entry is not authorization: the page url can be typed
        if (!getPrincipal().isSuperUser()) {
            throw new RestartResponseAtInterceptPageException(ErrorPage.class);
        }

        setVersioned(false);

        add(new FeedbackPanel("feedback"));

        add(new Link("create") {
            public void onClick() {
                setResponsePage(new GroupFormPage());
            }
        });

        LoadableDetachableModel groupListModel = new LoadableDetachableModel() {
            protected Object load() {
                return getJtrac().findAllUserGroups();
            }
        };

        final SimpleAttributeModifier sam = new SimpleAttributeModifier("class", "alt");

        add(new ListView("groups", groupListModel) {
            protected void populateItem(ListItem listItem) {
                final UserGroup group = (UserGroup) listItem.getModelObject();
                if (listItem.getIndex() % 2 == 1) {
                    listItem.add(sam);
                }
                listItem.add(new Label("name", group.getName()));
                String ldapName = group.getLdapGroupName();
                listItem.add(new Label("ldapGroupName", ldapName == null ? "" : ldapName));
                String desc = group.getDescription();
                listItem.add(new Label("description", desc == null ? "" : desc));
                listItem.add(new Label("memberCount", String.valueOf(group.getMembers().size())));
                listItem.add(new Label("roleCount", String.valueOf(group.getSpaceRoles().size())));
                listItem.add(new Label("active", group.isActive() ? "Y" : "N"));
                listItem.add(new Link("edit") {
                    public void onClick() {
                        setResponsePage(new GroupFormPage(group.getId()));
                    }
                });
                listItem.add(new Link("delete") {
                    public void onClick() {
                        getJtrac().removeUserGroup(group);
                        info(localize("group_list.deleted") + ": " + group.getName());
                    }
                });
            }
        });

    }

}
