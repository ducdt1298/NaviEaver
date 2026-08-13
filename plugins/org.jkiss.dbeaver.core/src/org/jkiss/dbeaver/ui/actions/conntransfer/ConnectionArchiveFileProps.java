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

import org.jkiss.code.NotNull;
import org.jkiss.dbeaver.utils.DataSourceUtils;

import java.util.ArrayList;
import java.util.List;

/**
 * NaviEaver: network handler properties that reference a local file, and the matching property that
 * holds the file <i>content</i> instead.
 * <p>
 * Both SSH and SSL prefer the path property and fail when the file is absent, so exporting a connection
 * portably means moving the content into the value property and dropping the path.
 * <ul>
 *     <li>SSH - {@code SSHUtils.loadHostConfiguration()} reads the secure {@code keyValue} property only
 *     when {@code keyPath} is empty; a non-empty {@code keyPath} is validated to exist.</li>
 *     <li>SSL - {@code SSLHandlerTrustStoreImpl.readCertificate()} reads {@code <prop>.value} only when
 *     {@code <prop>} is empty.</li>
 * </ul>
 * The names are hard-coded on purpose: {@code org.jkiss.dbeaver.core} does not depend on the SSH bundle,
 * and these keys are part of the persisted configuration format, so they cannot change silently.
 */
public class ConnectionArchiveFileProps {

    /** Reads a file into a text property. */
    public record FileProp(@NotNull String pathProperty, @NotNull String valueProperty, @NotNull String label) {
    }

    // SSHConstants.PROP_KEY_PATH / PROP_KEY_VALUE
    private static final String SSH_KEY_PATH = "keyPath";
    private static final String SSH_KEY_VALUE = "keyValue";
    // SSHConstants.MAX_JUMP_SERVERS
    private static final int MAX_JUMP_SERVERS = 5;

    // SSLHandlerTrustStoreImpl.CERT_VALUE_SUFFIX
    private static final String CERT_VALUE_SUFFIX = ".value";

    /**
     * Binary stores: their {@code .value} counterpart is not plain UTF-8 text, so they are reported to the
     * user instead of being embedded.
     */
    public static final List<String> BINARY_FILE_PROPS = List.of("ssl.keystore");

    private static final List<FileProp> FILE_PROPS = buildFileProps();

    private ConnectionArchiveFileProps() {
        // Constants only
    }

    @NotNull
    public static List<FileProp> getFileProps() {
        return FILE_PROPS;
    }

    @NotNull
    private static List<FileProp> buildFileProps() {
        List<FileProp> props = new ArrayList<>();
        props.add(new FileProp(SSH_KEY_PATH, SSH_KEY_VALUE, "SSH private key"));
        for (int i = 0; i < MAX_JUMP_SERVERS; i++) {
            String prefix = DataSourceUtils.getJumpServerSettingsPrefix(i);
            props.add(new FileProp(prefix + SSH_KEY_PATH, prefix + SSH_KEY_VALUE, "SSH private key (jump server " + (i + 1) + ")"));
        }
        // SSLHandlerTrustStoreImpl.PROP_SSL_CA_CERT / PROP_SSL_CLIENT_CERT / PROP_SSL_CLIENT_KEY
        props.add(new FileProp("ssl.ca.cert", "ssl.ca.cert" + CERT_VALUE_SUFFIX, "SSL CA certificate"));
        props.add(new FileProp("ssl.client.cert", "ssl.client.cert" + CERT_VALUE_SUFFIX, "SSL client certificate"));
        props.add(new FileProp("ssl.client.key", "ssl.client.key" + CERT_VALUE_SUFFIX, "SSL client key"));
        return List.copyOf(props);
    }
}
