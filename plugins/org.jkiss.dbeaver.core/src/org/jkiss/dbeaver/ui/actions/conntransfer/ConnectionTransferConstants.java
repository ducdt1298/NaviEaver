/*
 * DBeaver - Universal Database Manager
 * Copyright (C) 2010-2026 DBeaver Corp and others
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package org.jkiss.dbeaver.ui.actions.conntransfer;

/**
 * NaviEaver: shared constants of the portable connection archive ({@code *.nvconn}).
 */
public class ConnectionTransferConstants {

    public static final String FILE_EXT = ".nvconn";
    public static final String FILE_MASK = "*.nvconn";
    public static final String FILE_TYPE_NAME = "NaviEaver connections (*.nvconn)";

    public static final String FORMAT_NAME = "navieaver-connections";
    public static final int FORMAT_VERSION = 1;

    public static final int MIN_PASSPHRASE_LENGTH = 8;

    // Envelope attributes
    public static final String ATTR_FORMAT = "format";
    public static final String ATTR_VERSION = "version";
    public static final String ATTR_CREATED_AT = "createdAt";
    public static final String ATTR_CONNECTION_COUNT = "connectionCount";
    public static final String ATTR_KDF = "kdf";
    public static final String ATTR_CIPHER = "cipher";
    public static final String ATTR_PAYLOAD = "payload";
    public static final String ATTR_ALGORITHM = "algorithm";
    public static final String ATTR_ITERATIONS = "iterations";
    public static final String ATTR_KEY_BITS = "keyBits";
    public static final String ATTR_SALT = "salt";
    public static final String ATTR_TAG_BITS = "tagBits";
    public static final String ATTR_IV = "iv";

    // Payload (data-sources.json) attributes we post-process
    public static final String TAG_CONNECTIONS = "connections";
    public static final String TAG_FOLDERS = "folders";
    public static final String TAG_NETWORK_PROFILES = "network-profiles";
    public static final String TAG_AUTH_PROFILES = "auth-profiles";
    public static final String TAG_SAVED_FILTERS = "saved-filters";
    public static final String TAG_CONFIGURATION = "configuration";
    public static final String TAG_HANDLERS = "handlers";
    public static final String TAG_PROPERTIES = "properties";
    public static final String TAG_CREDENTIALS = "credentials";
    public static final String ATTR_NAME = "name";
    public static final String ATTR_FOLDER = "folder";
    public static final String ATTR_PARENT = "parent";
    public static final String ATTR_DRIVER = "driver";
    public static final String ATTR_PROVIDER = "provider";
    public static final String ATTR_HOST = "host";
    public static final String ATTR_DATABASE = "database";
    public static final String ATTR_URL = "url";
    public static final String ATTR_CONFIG_PROFILE = "config-profile";
    public static final String ATTR_SAVE_PASSWORD = "save-password";

    private ConnectionTransferConstants() {
        // Constants only
    }
}
