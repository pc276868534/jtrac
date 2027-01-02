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

package info.jtrac.util;

import info.jtrac.domain.Attachment;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;

/**
 * Utils that deal with Attachments, upload / download and file name String manipulation
 */

public class AttachmentUtils {    

    public static String cleanFileName(String path) {
        // the client browser could be on Unix or Windows, we don't know
        int index = path.lastIndexOf('/');
        if (index == -1) {
            index = path.lastIndexOf('\\');
        }
        return sanitizeFileName(index != -1 ? path.substring(index + 1) : path);
    }

    /**
     * strips control characters and path separators from a user supplied file
     * name. a raw file name ends up in the Content-Disposition header later, and
     * a carriage return there is header injection (a second forged header)
     */
    public static String sanitizeFileName(String name) {
        if (name == null) {
            return "";
        }
        StringBuilder sb = new StringBuilder(name.length());
        for (int i = 0; i < name.length(); i++) {
            char c = name.charAt(i);
            if (c < 0x20 || c == 0x7f || c == '/' || c == '\\' || c == '"') {
                sb.append('_');
            } else {
                sb.append(c);
            }
        }
        return sb.toString().trim();
    }

    /**
     * the file name as it may appear inside a quoted Content-Disposition
     * parameter: plain ascii only, quotes and control characters removed, and a
     * value that cannot be empty
     */
    public static String toAsciiHeaderFileName(String name) {
        String clean = sanitizeFileName(name);
        StringBuilder sb = new StringBuilder(clean.length());
        for (int i = 0; i < clean.length(); i++) {
            char c = clean.charAt(i);
            sb.append(c > 0x20 && c < 0x7f ? c : '_');
        }
        String result = sb.toString().trim();
        return result.length() == 0 ? "download" : result;
    }

    public static File getFile (Attachment attachment, String jtracHome) {
        return new File(jtracHome + "/attachments/" + attachment.getFilePrefix() + "_" + attachment.getFileName());
    }

	public static String guessFileType (Attachment attachment, String jtracHome) {
		String fileType ="application/octet-stream";
		try {
			File file = getFile(attachment, jtracHome);
			fileType = Files.probeContentType(file.toPath());
		} catch (IOException ioex) {
			//System.out.println("can't determine file type of "+attachment.getFileName()+": "+ioex.getMessage());
		}
		return fileType;
	}
}
