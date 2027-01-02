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

import info.jtrac.Jtrac;
import info.jtrac.wicket.JtracApplication;

import javax.servlet.http.Cookie;
import javax.servlet.http.HttpServletRequest;

import org.apache.wicket.Request;
import org.apache.wicket.behavior.HeaderContributor;
import org.apache.wicket.markup.html.IHeaderContributor;
import org.apache.wicket.markup.html.IHeaderResponse;
import org.apache.wicket.protocol.http.WebRequest;

/**
 * utilities for http, web related stuff etc
 */
public class WebUtils {

    /**
     * the cookie value is a credential (a login ticket), so it is masked here.
     * debug logs are routinely copied around and must never contain a value that
     * can be replayed
     */
    public static String getDebugStringForCookie(Cookie cookie) {
        return  "domain: '" + cookie.getDomain() + "', " 
                + "name: '" + cookie.getName() + "', " 
                + "path: '" + cookie.getPath() + "', " 
                + "value: '" + maskValue(cookie.getValue()) + "', " 
                + "secure: '" + cookie.getSecure() + "', " 
                + "version: '" + cookie.getVersion() + "', " 
                + "maxAge: '" + cookie.getMaxAge() + "', " 
                + "comment: '" + cookie.getComment() + "'";
    }

    private static String maskValue(String value) {
        if (value == null || value.length() == 0) {
            return "";
        }
        return "***(" + value.length() + " chars)";
    }

    /**
     * value of the named cookie of the current request, or null
     */
    public static String getCookieValue(Request request, String cookieName) {
        if (request == null || !(request instanceof WebRequest)) {
            return null;
        }
        Cookie[] cookies = ((WebRequest) request).getCookies();
        if (cookies == null) {
            return null;
        }
        for (Cookie c : cookies) {
            if (cookieName.equals(c.getName())) {
                return c.getValue();
            }
        }
        return null;
    }

    /**
     * renew the http session id on login (session fixation hardening). server
     * side session content is preserved, only the id the browser holds changes.
     * a container without servlet 3.1 support simply logs a warning.
     */
    public static void renewSessionId(HttpServletRequest request) {
        if (request == null) {
            return;
        }
        try {
            request.changeSessionId();
        } catch (Throwable t) {
            System.err.println("could not renew session id after login: " + t);
        }
    }
 
 	public static HeaderContributor getColorChangeHeaderContributor() {
		Jtrac jtrac = JtracApplication.get().getJtrac();
		String colorGray = jtrac.loadConfig("jtrac.color.gray", "#CCCCCC");
		String colorHeader = jtrac.loadConfig("jtrac.color.header", "#E1ECFE");
		String colorLightBlue = jtrac.loadConfig("jtrac.color.lightblue", "#E1ECFE");
		String colorMediumBlue = jtrac.loadConfig("jtrac.color.mediumblue", "#C3D9FF");
		String colorDarkBlue = jtrac.loadConfig("jtrac.color.darkblue", "#0000D9");
		String colorError = jtrac.loadConfig("jtrac.color.error", "#CC2200");
		String colorErrorBg = jtrac.loadConfig("jtrac.color.errorbg", "#FFB6C1");

		return new HeaderContributor(new IHeaderContributor() {
			public void renderHead(IHeaderResponse response) {
				String js = "var r = document.querySelector(':root');\n"
						+ "r.style.setProperty('--header', '"+colorHeader+"');\n"
						+ "r.style.setProperty('--lightblue', '"+colorLightBlue+"');\n"
						+ "r.style.setProperty('--mediumblue', '"+colorMediumBlue+"');\n"
						+ "r.style.setProperty('--darkblue', '"+colorDarkBlue+"');\n"
						+ "r.style.setProperty('--error', '"+colorError+"');\n"
						+ "r.style.setProperty('--errorbg', '"+colorErrorBg+"');\n"
						+ "r.style.setProperty('--gray', '"+colorGray+"');\n";
				response.renderOnDomReadyJavascript(js);
			}
		});
    }
}
