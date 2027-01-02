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

import info.jtrac.domain.Attachment;
import info.jtrac.util.AttachmentUtils;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStream;
import java.io.UnsupportedEncodingException;
import java.net.URLEncoder;

import org.springframework.util.StringUtils;

import org.apache.wicket.IRequestTarget;
import org.apache.wicket.RequestCycle;
import org.apache.wicket.markup.html.basic.Label;
import org.apache.wicket.markup.html.internal.HtmlHeaderContainer;
import org.apache.wicket.markup.html.link.Link;
import org.apache.wicket.protocol.http.WebResponse;
import org.apache.wicket.util.io.Streams;

/**
 * link for downloading an attachment
 */
public class AttachmentLinkPanel extends BasePanel {

    public AttachmentLinkPanel (String id, final Attachment attachment) {
        super(id);

        if (attachment == null) {
            add(new Label("attachment", ""));
            setVisible(false);
            return;
        }

        final String fileName = attachment.getFileName();

        Link link = new Link("attachment") {
            // adapted from wicket.markup.html.link.DownloadLink
            // with the difference that the File is instantiated only after onClick
			@Override
            public void onClick() {
                getRequestCycle().setRequestTarget(new IRequestTarget() {

					@Override
                    public void detach (RequestCycle requestCycle) { }

					@Override
                    public void respond (RequestCycle requestCycle) {
                        WebResponse r = (WebResponse) requestCycle.getResponse();
						String fileType = AttachmentUtils.guessFileType(attachment, getJtrac().getJtracHome());
						
                        // https://stackoverflow.com/questions/30307406/wicket-webresponse-attachment-header-with-utf-8-charackers
						String asciiFileName = AttachmentUtils.toAsciiHeaderFileName(attachment.getFileName());
						String encodedFileName = "";
						try {
							encodedFileName = URLEncoder.encode(attachment.getFileName(), "UTF-8").replace("+", "%20");
						} catch (UnsupportedEncodingException ex) { }

						// only real images and plain text may be shown inline, anything else
						// is forced as a download so an uploaded html/svg cannot run script
						boolean inlineSafe = isInlineSafe(fileType);
						if (openNewWindow() && inlineSafe) {
							r.setHeader("Content-Disposition", "inline; filename=\"" + asciiFileName + "\"; filename*=UTF-8''" + encodedFileName);
						} else {
							r.setHeader("Content-Disposition", "attachment; filename=\"" + asciiFileName + "\"; filename*=UTF-8''" + encodedFileName);
						}
                        try {
                            File file = AttachmentUtils.getFile(attachment, getJtrac().getJtracHome());
                            InputStream is = new FileInputStream(file);
                            try {
                                Streams.copy(is, r.getOutputStream());
                            } catch (IOException e) {
                                throw new RuntimeException(e);
                            } finally {
                                try {
                                    is.close();
                                } catch (IOException e) {
                                    throw new RuntimeException(e);
                                }
                            }
                        } catch (FileNotFoundException e) {
                            throw new RuntimeException(e);
                        }
                    }
                });
            }

			@Override
			public void renderHead (HtmlHeaderContainer container) {
				if (openNewWindow()) {
					container.getHeaderResponse().renderString("<style>#oldStyle { display: none; } #newStyle { display: inline}</style>");
				} else {
					container.getHeaderResponse().renderString("<style>#oldStyle { display: inline; } #newStyle { display: none}</style>");
				}
			}
        };

        link.add(new Label("fileName", fileName));
        add(link);
    }

	protected boolean openNewWindow() {
		String openNewWindow = getJtrac().loadConfig("attachments.openNewWindow");
		if (StringUtils.hasText(openNewWindow)) {
			return openNewWindow.trim().equalsIgnoreCase("true");
		} else {
			return true;
		}
	}

    /**
     * inline rendering is limited to raster images and plain text. html, svg and
     * anything the container might sniff would otherwise run in the jtrac origin
     */
    private static boolean isInlineSafe(String fileType) {
        if (fileType == null) {
            return false;
        }
        String type = fileType.toLowerCase();
        if (type.equals("text/plain")) {
            return true;
        }
        return type.equals("image/png") || type.equals("image/jpeg") || type.equals("image/gif")
                || type.equals("image/bmp") || type.equals("image/webp");
    }
}
