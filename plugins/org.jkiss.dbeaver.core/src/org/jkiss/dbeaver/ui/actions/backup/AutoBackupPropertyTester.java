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
package org.jkiss.dbeaver.ui.actions.backup;

import org.eclipse.core.expressions.PropertyTester;
import org.jkiss.dbeaver.model.navigator.DBNNode;

/**
 * NaviEaver: property tester that gates the "Auto Backup..." menu item to navigator connection /
 * database / schema nodes of a backup-capable database (Postgres, MySQL).
 */
public class AutoBackupPropertyTester extends PropertyTester {

    public static final String NAMESPACE = "org.jkiss.dbeaver.core.autobackup";
    public static final String PROP_SUPPORTED = "supported";

    @Override
    public boolean test(Object receiver, String property, Object[] args, Object expectedValue) {
        if (!(receiver instanceof DBNNode node)) {
            return false;
        }
        if (PROP_SUPPORTED.equals(property)) {
            return AutoBackupHandler.isSupported(node);
        }
        return false;
    }
}
