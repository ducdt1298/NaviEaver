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

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import org.jkiss.dbeaver.Log;
import org.jkiss.dbeaver.model.DBPDataSourceContainer;
import org.jkiss.dbeaver.model.DBPDataSourceFolder;
import org.jkiss.dbeaver.model.app.DBPDataSourceRegistry;
import org.jkiss.dbeaver.model.connection.DBPDriver;
import org.jkiss.dbeaver.model.runtime.DBRProgressMonitor;
import org.jkiss.dbeaver.registry.DataSourceConfigurationManagerBuffer;
import org.jkiss.dbeaver.registry.DataSourceMemoryStorage;
import org.jkiss.dbeaver.registry.DataSourcePersistentRegistry;
import org.jkiss.dbeaver.registry.DataSourceProviderRegistry;
import org.jkiss.utils.CommonUtils;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;

/**
 * NaviEaver: reads a portable connection archive and merges the selected connections into a project.
 * <p>
 * The archive payload is the standard {@code data-sources.json} format, so importing is done by the
 * regular parser through {@link DataSourcePersistentRegistry#loadDataSources}. This class only decides
 * <i>what</i> is fed to it: the selected subset, with ids/names/folders rewritten according to the
 * conflict resolution the user picked.
 */
public class ConnectionImportProcessor {

    private static final Log log = Log.getLog(ConnectionImportProcessor.class);

    public enum ConflictPolicy {
        CREATE_COPY("Create a copy"),
        OVERWRITE("Overwrite existing"),
        SKIP("Skip");

        private final String title;

        ConflictPolicy(String title) {
            this.title = title;
        }

        public String getTitle() {
            return title;
        }
    }

    /** A connection found in the archive, as presented on the import page. */
    public static class ImportEntry {
        private final String id;
        private final String name;
        private final String providerId;
        private final String driverId;
        private final String target;
        private final String folder;
        private final DBPDriver driver;
        private boolean checked = true;

        ImportEntry(String id, String name, String providerId, String driverId, String target, String folder, DBPDriver driver) {
            this.id = id;
            this.name = name;
            this.providerId = providerId;
            this.driverId = driverId;
            this.target = target;
            this.folder = folder;
            this.driver = driver;
        }

        public String getId() {
            return id;
        }

        public String getName() {
            return name;
        }

        public String getDriverId() {
            return driverId;
        }

        public String getDriverLabel() {
            return driver != null ? driver.getName() : CommonUtils.notEmpty(driverId);
        }

        public String getTarget() {
            return target;
        }

        public String getFolder() {
            return folder;
        }

        public boolean isDriverInstalled() {
            return driver != null;
        }

        public boolean isChecked() {
            return checked;
        }

        public void setChecked(boolean checked) {
            this.checked = checked;
        }

        @Nullable
        DBPDriver getDriver() {
            return driver;
        }

        String getProviderId() {
            return providerId;
        }
    }

    /** Decrypted archive: the raw configuration plus the connection list extracted from it. */
    public record ArchiveContents(@NotNull JsonObject config, @NotNull List<ImportEntry> entries) {
    }

    public record ImportSummary(int added, int updated, int skipped, @NotNull List<String> missingDrivers) {
    }

    private ConnectionImportProcessor() {
        // Utility class
    }

    /**
     * Decrypts and parses the archive. Fails with a user-readable message on a wrong passphrase.
     */
    @NotNull
    public static ArchiveContents read(@NotNull Path archiveFile, @NotNull char[] passphrase)
        throws DBException, IOException {
        String archiveText = Files.readString(archiveFile, StandardCharsets.UTF_8);
        byte[] payload = ConnectionArchiveCrypto.decrypt(archiveText, passphrase);

        JsonObject config;
        try {
            config = JsonParser.parseString(new String(payload, StandardCharsets.UTF_8)).getAsJsonObject();
        } catch (RuntimeException e) {
            throw new ConnectionArchiveException("Connection archive content is damaged.");
        }
        JsonObject connections = config.getAsJsonObject(ConnectionTransferConstants.TAG_CONNECTIONS);
        if (connections == null || connections.size() == 0) {
            throw new ConnectionArchiveException("Connection archive does not contain any connections.");
        }

        List<ImportEntry> entries = new ArrayList<>();
        for (Map.Entry<String, JsonElement> entry : connections.entrySet()) {
            JsonObject connection = ConnectionExportProcessor.asObject(entry.getValue());
            if (connection == null) {
                continue;
            }
            String providerId = ConnectionExportProcessor.getString(connection, ConnectionTransferConstants.ATTR_PROVIDER);
            String driverId = ConnectionExportProcessor.getString(connection, ConnectionTransferConstants.ATTR_DRIVER);
            JsonObject configuration = connection.getAsJsonObject(ConnectionTransferConstants.TAG_CONFIGURATION);
            entries.add(new ImportEntry(
                entry.getKey(),
                CommonUtils.notEmpty(ConnectionExportProcessor.getString(connection, ConnectionTransferConstants.ATTR_NAME)),
                CommonUtils.notEmpty(providerId),
                CommonUtils.notEmpty(driverId),
                describeTarget(configuration),
                CommonUtils.notEmpty(ConnectionExportProcessor.getString(connection, ConnectionTransferConstants.ATTR_FOLDER)),
                findDriver(providerId, driverId)));
        }
        return new ArchiveContents(config, entries);
    }

    /**
     * Merges the selected connections into the target registry and persists the result.
     */
    @NotNull
    public static ImportSummary apply(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBPDataSourceRegistry registry,
        @NotNull ArchiveContents contents,
        @NotNull List<ImportEntry> selected,
        @Nullable DBPDataSourceFolder targetFolder,
        @NotNull ConflictPolicy conflictPolicy
    ) throws DBException {
        if (selected.isEmpty()) {
            throw new ConnectionArchiveException("No connections selected for import.");
        }
        if (!(registry instanceof DataSourcePersistentRegistry persistentRegistry)) {
            throw new ConnectionArchiveException("Connection registry of this project does not support import.");
        }

        monitor.beginTask("Import connections", 3);
        try {
            monitor.subTask("Prepare connection configuration");
            JsonObject config = contents.config().deepCopy();
            JsonObject connections = config.getAsJsonObject(ConnectionTransferConstants.TAG_CONNECTIONS);

            Set<String> existingIds = new HashSet<>();
            Set<String> existingNames = new HashSet<>();
            for (DBPDataSourceContainer ds : registry.getDataSources()) {
                existingIds.add(ds.getId());
                existingNames.add(ds.getName());
            }

            Set<String> selectedIds = new HashSet<>();
            for (ImportEntry entry : selected) {
                selectedIds.add(entry.getId());
            }
            // Drop everything the user did not check
            for (String id : ConnectionExportProcessor.memberNames(connections)) {
                if (!selectedIds.contains(id)) {
                    connections.remove(id);
                }
            }

            int added = 0;
            int updated = 0;
            int skipped = 0;
            List<String> missingDrivers = new ArrayList<>();
            Set<String> takenNames = new HashSet<>(existingNames);

            for (ImportEntry entry : selected) {
                JsonObject connection = ConnectionExportProcessor.asObject(connections.get(entry.getId()));
                if (connection == null) {
                    continue;
                }
                if (!entry.isDriverInstalled()) {
                    missingDrivers.add(entry.getName() + " (" + entry.getDriverId() + ")");
                }
                String name = CommonUtils.notEmpty(
                    ConnectionExportProcessor.getString(connection, ConnectionTransferConstants.ATTR_NAME));
                boolean idConflict = existingIds.contains(entry.getId());
                boolean nameConflict = existingNames.contains(name);

                if (idConflict || nameConflict) {
                    switch (conflictPolicy) {
                        case SKIP -> {
                            connections.remove(entry.getId());
                            skipped++;
                            continue;
                        }
                        case OVERWRITE -> {
                            if (!idConflict) {
                                // Same name but a different id - reuse the existing id so it is updated in place
                                String existingId = findDataSourceIdByName(registry, name);
                                if (existingId != null) {
                                    connections.remove(entry.getId());
                                    connections.add(existingId, connection);
                                }
                            }
                            updated++;
                        }
                        case CREATE_COPY -> {
                            String uniqueName = generateUniqueName(name, takenNames);
                            connection.addProperty(ConnectionTransferConstants.ATTR_NAME, uniqueName);
                            takenNames.add(uniqueName);
                            String newId = generateNewId(entry, existingIds);
                            connections.remove(entry.getId());
                            connections.add(newId, connection);
                            existingIds.add(newId);
                            added++;
                        }
                    }
                } else {
                    takenNames.add(name);
                    added++;
                }
            }

            if (connections.size() == 0) {
                return new ImportSummary(0, 0, skipped, missingDrivers);
            }

            applyTargetFolder(config, connections, targetFolder);
            preserveSavedFilters(monitor, persistentRegistry, config);
            monitor.worked(1);

            monitor.subTask("Register connections");
            byte[] data = config.toString().getBytes(StandardCharsets.UTF_8);
            DataSourceConfigurationManagerBuffer buffer = new DataSourceConfigurationManagerBuffer();
            buffer.setData(data);
            persistentRegistry.loadDataSources(
                List.of(new DataSourceMemoryStorage(data)),
                buffer,
                null,
                true,
                // Never purge: everything absent from the archive must stay untouched
                false);
            monitor.worked(1);

            monitor.subTask("Save configuration");
            persistentRegistry.saveDataSources();
            monitor.worked(1);

            return new ImportSummary(added, updated, skipped, missingDrivers);
        } finally {
            monitor.done();
        }
    }

    /**
     * Re-parents the imported connections (and the folder tree that comes with them) under the folder the
     * user picked. Missing folder segments are created by the parser itself.
     */
    private static void applyTargetFolder(
        @NotNull JsonObject config,
        @NotNull JsonObject connections,
        @Nullable DBPDataSourceFolder targetFolder
    ) {
        if (targetFolder == null) {
            return;
        }
        String targetPath = targetFolder.getFolderPath();
        for (Map.Entry<String, JsonElement> entry : connections.entrySet()) {
            JsonObject connection = ConnectionExportProcessor.asObject(entry.getValue());
            if (connection == null) {
                continue;
            }
            String folder = ConnectionExportProcessor.getString(connection, ConnectionTransferConstants.ATTR_FOLDER);
            connection.addProperty(
                ConnectionTransferConstants.ATTR_FOLDER,
                CommonUtils.isEmpty(folder) ? targetPath : targetPath + "/" + folder);
        }
        JsonObject folders = config.getAsJsonObject(ConnectionTransferConstants.TAG_FOLDERS);
        if (folders != null) {
            for (Map.Entry<String, JsonElement> entry : folders.entrySet()) {
                JsonObject folder = ConnectionExportProcessor.asObject(entry.getValue());
                if (folder == null) {
                    continue;
                }
                String parent = ConnectionExportProcessor.getString(folder, ConnectionTransferConstants.ATTR_PARENT);
                folder.addProperty(
                    ConnectionTransferConstants.ATTR_PARENT,
                    CommonUtils.isEmpty(parent) ? targetPath : targetPath + "/" + parent);
            }
        }
    }

    /**
     * {@code loadDataSources} clears the registry saved filters before parsing, and the archive does not
     * carry them - copy the ones the target project already has into the configuration being loaded so they
     * survive the import.
     */
    private static void preserveSavedFilters(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DataSourcePersistentRegistry registry,
        @NotNull JsonObject config
    ) {
        try {
            DataSourceConfigurationManagerBuffer snapshot = new DataSourceConfigurationManagerBuffer();
            registry.saveConfigurationToManager(monitor, snapshot, ds -> false);
            byte[] data = snapshot.getData();
            if (data == null) {
                return;
            }
            JsonObject current = JsonParser.parseString(new String(data, StandardCharsets.UTF_8)).getAsJsonObject();
            JsonObject savedFilters = current.getAsJsonObject(ConnectionTransferConstants.TAG_SAVED_FILTERS);
            if (savedFilters != null && savedFilters.size() > 0) {
                config.add(ConnectionTransferConstants.TAG_SAVED_FILTERS, savedFilters);
            }
        } catch (Exception e) {
            log.warn("Cannot preserve saved filters of the target project", e);
        }
    }

    @Nullable
    private static String findDataSourceIdByName(@NotNull DBPDataSourceRegistry registry, @NotNull String name) {
        for (DBPDataSourceContainer ds : registry.getDataSources()) {
            if (name.equals(ds.getName())) {
                return ds.getId();
            }
        }
        return null;
    }

    @NotNull
    private static String generateUniqueName(@NotNull String name, @NotNull Set<String> takenNames) {
        if (!takenNames.contains(name)) {
            return name;
        }
        for (int index = 1; ; index++) {
            String candidate = name + " " + index;
            if (!takenNames.contains(candidate)) {
                return candidate;
            }
        }
    }

    /**
     * Mirrors {@code DataSourceDescriptor.generateNewId()} but also works when the driver is not installed
     * on this machine.
     */
    @NotNull
    private static String generateNewId(@NotNull ImportEntry entry, @NotNull Set<String> existingIds) {
        String driverId = entry.getDriver() != null ? entry.getDriver().getId() : entry.getDriverId();
        if (CommonUtils.isEmpty(driverId)) {
            driverId = "datasource";
        }
        Random random = new Random();
        while (true) {
            long rnd = random.nextLong();
            if (rnd < 0) {
                rnd = -rnd;
            }
            String id = driverId + "-" + Long.toHexString(System.currentTimeMillis()) + "-" + Long.toHexString(rnd);
            if (!existingIds.contains(id)) {
                return id;
            }
        }
    }

    @Nullable
    private static DBPDriver findDriver(@Nullable String providerId, @Nullable String driverId) {
        if (CommonUtils.isEmpty(driverId)) {
            return null;
        }
        DataSourceProviderRegistry providerRegistry = DataSourceProviderRegistry.getInstance();
        if (!CommonUtils.isEmpty(providerId)) {
            var provider = providerRegistry.getDataSourceProvider(providerId);
            if (provider != null) {
                return provider.getDriver(driverId);
            }
            return null;
        }
        return providerRegistry.findDriver(driverId);
    }

    @NotNull
    private static String describeTarget(@Nullable JsonObject configuration) {
        if (configuration == null) {
            return "";
        }
        String host = ConnectionExportProcessor.getString(configuration, ConnectionTransferConstants.ATTR_HOST);
        String database = ConnectionExportProcessor.getString(configuration, ConnectionTransferConstants.ATTR_DATABASE);
        if (!CommonUtils.isEmpty(host)) {
            return CommonUtils.isEmpty(database) ? host : host + "/" + database;
        }
        return CommonUtils.notEmpty(ConnectionExportProcessor.getString(configuration, ConnectionTransferConstants.ATTR_URL));
    }
}
