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
package org.jkiss.dbeaver.model.ai;

import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.model.DBPDataSourceContainer;
import org.jkiss.dbeaver.model.connection.DBPConnectionConfiguration;
import org.jkiss.dbeaver.model.connection.DBPDriver;
import org.jkiss.dbeaver.model.net.DBWUtils;

/**
 * NaviEaver: decides whether AI tool calls on a connection can skip their confirmation prompt.
 * <p>
 * Tools that reach real data are declared {@code defaultAllowMode="ASK"}, so the chat asks every time.
 * That is right for a server holding other people data and tiresome for a database running on the same
 * machine as the editor, which is what {@link AIConstants#AI_TRUST_LOCAL_CONNECTIONS} is for. It is off
 * by default: turning it on is a decision the user makes once, not something a build changes for them.
 */
public final class AIDataAccessPolicy {

    private AIDataAccessPolicy() {
    }

    /**
     * True when the user has opted in AND this connection really is local.
     * <p>
     * The host cannot simply be read from the configuration. Once an SSH tunnel is up,
     * {@code DBWUtils.updateConfigWithTunnelInfo} rewrites the configured host to 127.0.0.1 and points
     * the port at the local end of the tunnel - so a database on the other side of the world reports a
     * loopback address. {@code DBWUtils.getTargetTunnelHostName} is the existing counter-measure: when
     * the host looks local it walks the enabled TUNNEL handlers and returns the real target host, which
     * then correctly fails the local test.
     */
    public static boolean isTrustedLocalConnection(@Nullable DBPDataSourceContainer container) {
        if (container == null) {
            return false;
        }
        if (!container.getPreferenceStore().getBoolean(AIConstants.AI_TRUST_LOCAL_CONNECTIONS)) {
            return false;
        }
        DBPDriver driver = container.getDriver();
        if (driver != null && driver.isEmbedded()) {
            // SQLite/H2 file databases have no host at all - the data never leaves this machine.
            return true;
        }
        DBPConnectionConfiguration configuration = container.getConnectionConfiguration();
        return DBWUtils.isLocalAddress(DBWUtils.getTargetTunnelHostName(container, configuration));
    }
}
