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

import java.io.UnsupportedEncodingException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;

import org.acegisecurity.providers.encoding.Md5PasswordEncoder;
import org.acegisecurity.providers.encoding.PasswordEncoder;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * password encoder that replaces the unsalted md5 of stock jtrac with a salted
 * sha-256, without breaking existing installations:
 *
 * - new and changed passwords are stored as "sha256$&lt;salt&gt;$&lt;hash&gt;"
 * - a stored value in that format is verified with sha-256 and its own salt
 * - anything else is treated as a legacy md5 (or whatever the fallback encoder
 *   produces) and verified exactly like before, so nobody gets locked out when
 *   the war is replaced
 *
 * the migration is lazy: on the first successful login the plain text password
 * is available for a moment, JtracApplication then rewrites the stored hash in
 * the new format. the users table is not changed in any way.
 */
public class SaltedSha256PasswordEncoder implements PasswordEncoder {

    private static final Logger logger = LoggerFactory.getLogger(SaltedSha256PasswordEncoder.class);

    /** marks a value that was produced by this encoder */
    public static final String PREFIX = "sha256$";

    private static final String ALGORITHM = "SHA-256";
    private static final int SALT_BYTES = 8;

    private final SecureRandom random = new SecureRandom();
    private final PasswordEncoder fallback = new Md5PasswordEncoder();

    public String encodePassword(String rawPass, Object salt) {
        byte[] saltBytes = new byte[SALT_BYTES];
        random.nextBytes(saltBytes);
        String saltHex = toHex(saltBytes);
        return PREFIX + saltHex + "$" + hash(saltHex, rawPass);
    }

    public boolean isPasswordValid(String encPass, String rawPass, Object salt) {
        if (encPass == null) {
            return false;
        }
        if (encPass.startsWith(PREFIX)) {
            int first = PREFIX.length();
            int second = encPass.indexOf('$', first);
            if (second < 0) {
                logger.warn("malformed stored password hash, refusing to authenticate");
                return false;
            }
            String storedSalt = encPass.substring(first, second);
            String storedHash = encPass.substring(second + 1);
            String computed = hash(storedSalt, rawPass);
            return constantTimeEquals(storedHash, computed);
        }
        // legacy format (unsalted md5), verified by the original encoder
        return fallback.isPasswordValid(encPass, rawPass, salt);
    }

    /** true when the stored value still needs to be re-hashed after a login */
    public static boolean isLegacyHash(String encPass) {
        return encPass == null || !encPass.startsWith(PREFIX);
    }

    private String hash(String saltHex, String rawPass) {
        try {
            MessageDigest digest = MessageDigest.getInstance(ALGORITHM);
            digest.reset();
            digest.update(saltHex.getBytes("UTF-8"));
            digest.update(null == rawPass ? new byte[0] : rawPass.getBytes("UTF-8"));
            return toHex(digest.digest());
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 not available", e);
        } catch (UnsupportedEncodingException e) {
            throw new IllegalStateException("UTF-8 not available", e);
        }
    }

    private static boolean constantTimeEquals(String a, String b) {
        if (a == null || b == null || a.length() != b.length()) {
            return false;
        }
        int diff = 0;
        for (int i = 0; i < a.length(); i++) {
            diff |= a.charAt(i) ^ b.charAt(i);
        }
        return diff == 0;
    }

    public static String toHex(byte[] bytes) {
        StringBuilder sb = new StringBuilder(bytes.length * 2);
        for (int i = 0; i < bytes.length; i++) {
            int value = bytes[i] & 0xff;
            if (value < 16) {
                sb.append('0');
            }
            sb.append(Integer.toHexString(value));
        }
        return sb.toString();
    }
}
