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
import org.jkiss.dbeaver.model.app.DBPDataSourceRegistry;
import org.jkiss.dbeaver.model.net.DBWHandlerConfiguration;
import org.jkiss.dbeaver.model.runtime.DBRProgressMonitor;
import org.jkiss.dbeaver.registry.DataSourceConfigurationManagerBuffer;
import org.jkiss.dbeaver.registry.DataSourcePersistentRegistry;
import org.jkiss.utils.CommonUtils;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * NaviEaver: builds the portable, passphrase-encrypted connection archive.
 * <p>
 * The configuration itself is produced by the standard serializer through
 * {@link DataSourcePersistentRegistry#saveConfigurationToManager} with a
 * {@link DataSourceConfigurationManagerBuffer}. Because that buffer reports {@code isSecure() == true},
 * the serializer writes credentials inline into the JSON instead of a separate
 * {@code credentials-config.json}, which is exactly what a single portable file needs.
 * <p>
 * On top of that this class:
 * <ul>
 *     <li>prunes registry-wide sections the serializer always writes in full (folders, profiles, filters)
 *     down to what the exported connections actually reference;</li>
 *     <li>inlines referenced key/certificate files so the archive does not depend on paths of the source
 *     machine (see {@link ConnectionArchiveFileProps});</li>
 *     <li>encrypts everything with the user passphrase.</li>
 * </ul>
 * The live data source descriptors are never modified - all rewriting happens on the produced JSON.
 */
public class ConnectionExportProcessor {

    private static final Log log = Log.getLog(ConnectionExportProcessor.class);

    public enum FileStatus {
        EMBEDDED("Will be embedded"),
        MISSING("File not found - will be skipped"),
        BINARY("Binary store - not embedded, copy the file manually");

        private final String title;

        FileStatus(String title) {
            this.title = title;
        }

        public String getTitle() {
            return title;
        }
    }

    /** A local file referenced by a connection, shown to the user before the export runs. */
    public record ReferencedFile(
        @NotNull String connectionName,
        @NotNull String label,
        @NotNull String filePath,
        @NotNull FileStatus status
    ) {
    }

    public record ExportResult(int connectionCount, int embeddedFileCount, @NotNull List<ReferencedFile> files) {
    }

    private ConnectionExportProcessor() {
        // Utility class
    }

    /**
     * Collects the key/certificate files referenced by the given connections, so the export page can show
     * what will travel inside the archive.
     */
    @NotNull
    public static List<ReferencedFile> scanReferencedFiles(@NotNull List<DBPDataSourceContainer> dataSources) {
        List<ReferencedFile> result = new ArrayList<>();
        for (DBPDataSourceContainer dataSource : dataSources) {
            for (DBWHandlerConfiguration handler : dataSource.getConnectionConfiguration().getHandlers()) {
                if (!handler.isEnabled()) {
                    continue;
                }
                for (ConnectionArchiveFileProps.FileProp prop : ConnectionArchiveFileProps.getFileProps()) {
                    String path = handler.getStringProperty(prop.pathProperty());
                    if (CommonUtils.isEmpty(path)) {
                        continue;
                    }
                    result.add(new ReferencedFile(
                        dataSource.getName(),
                        prop.label(),
                        path,
                        isReadableFile(path) ? FileStatus.EMBEDDED : FileStatus.MISSING));
                }
                for (String binaryProp : ConnectionArchiveFileProps.BINARY_FILE_PROPS) {
                    String path = handler.getStringProperty(binaryProp);
                    if (!CommonUtils.isEmpty(path)) {
                        result.add(new ReferencedFile(dataSource.getName(), binaryProp, path, FileStatus.BINARY));
                    }
                }
            }
        }
        return result;
    }

    /**
     * Serializes the selected connections, embeds referenced files, encrypts the result and writes it to
     * {@code targetFile}.
     */
    @NotNull
    public static ExportResult exportConnections(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBPDataSourceRegistry registry,
        @NotNull List<DBPDataSourceContainer> dataSources,
        @NotNull Path targetFile,
        @NotNull char[] passphrase
    ) throws DBException, IOException {
        if (dataSources.isEmpty()) {
            throw new ConnectionArchiveException("No connections selected for export.");
        }
        if (!(registry instanceof DataSourcePersistentRegistry persistentRegistry)) {
            throw new ConnectionArchiveException("Connection registry of this project does not support export.");
        }

        monitor.beginTask("Export connections", 4);
        try {
            monitor.subTask("Serialize connection configuration");
            Set<String> selectedIds = new HashSet<>();
            for (DBPDataSourceContainer dataSource : dataSources) {
                selectedIds.add(dataSource.getId());
            }
            DataSourceConfigurationManagerBuffer buffer = new DataSourceConfigurationManagerBuffer();
            persistentRegistry.saveConfigurationToManager(monitor, buffer, ds -> selectedIds.contains(ds.getId()));
            byte[] rawData = buffer.getData();
            if (rawData == null) {
                throw new ConnectionArchiveException("Connection configuration is empty.");
            }
            JsonObject config = JsonParser.parseString(new String(rawData, StandardCharsets.UTF_8)).getAsJsonObject();
            monitor.worked(1);

            monitor.subTask("Remove unrelated configuration");
            pruneUnrelatedSections(config);
            monitor.worked(1);

            monitor.subTask("Embed key and certificate files");
            List<ReferencedFile> files = embedReferencedFiles(config, dataSources);
            monitor.worked(1);

            monitor.subTask("Encrypt archive");
            JsonObject connections = config.getAsJsonObject(ConnectionTransferConstants.TAG_CONNECTIONS);
            int connectionCount = connections == null ? 0 : connections.size();
            String archive = ConnectionArchiveCrypto.encrypt(
                config.toString().getBytes(StandardCharsets.UTF_8),
                passphrase,
                Instant.now().toString(),
                connectionCount);
            Files.writeString(targetFile, archive, StandardCharsets.UTF_8);
            monitor.worked(1);

            int embedded = (int) files.stream().filter(f -> f.status() == FileStatus.EMBEDDED).count();
            return new ExportResult(connectionCount, embedded, files);
        } finally {
            monitor.done();
        }
    }

    /**
     * The serializer writes {@code folders}, {@code network-profiles}, {@code auth-profiles} and
     * {@code saved-filters} for the whole registry regardless of the data source filter. Keep only what the
     * exported connections reference, so the archive does not leak the rest of the workspace.
     */
    private static void pruneUnrelatedSections(@NotNull JsonObject config) {
        config.remove(ConnectionTransferConstants.TAG_SAVED_FILTERS);

        JsonObject connections = config.getAsJsonObject(ConnectionTransferConstants.TAG_CONNECTIONS);
        if (connections == null) {
            return;
        }

        Set<String> usedFolders = new HashSet<>();
        Set<String> usedProfiles = new HashSet<>();
        for (Map.Entry<String, JsonElement> entry : connections.entrySet()) {
            JsonObject connection = asObject(entry.getValue());
            if (connection == null) {
                continue;
            }
            String folderPath = getString(connection, ConnectionTransferConstants.ATTR_FOLDER);
            if (!CommonUtils.isEmpty(folderPath)) {
                // Keep the whole chain: "A/B/C" also needs "A" and "A/B"
                String[] segments = folderPath.split("/");
                StringBuilder path = new StringBuilder();
                for (String segment : segments) {
                    if (path.length() > 0) {
                        path.append('/');
                    }
                    path.append(segment);
                    usedFolders.add(path.toString());
                }
            }
            JsonObject configuration = connection.getAsJsonObject(ConnectionTransferConstants.TAG_CONFIGURATION);
            if (configuration != null) {
                String profile = getString(configuration, ConnectionTransferConstants.ATTR_CONFIG_PROFILE);
                if (!CommonUtils.isEmpty(profile)) {
                    usedProfiles.add(profile);
                }
            }
        }

        pruneFolders(config, usedFolders);
        pruneProfiles(config.getAsJsonObject(ConnectionTransferConstants.TAG_NETWORK_PROFILES), usedProfiles);
        pruneProfiles(config.getAsJsonObject(ConnectionTransferConstants.TAG_AUTH_PROFILES), usedProfiles);
    }

    private static void pruneFolders(@NotNull JsonObject config, @NotNull Set<String> usedFolders) {
        JsonObject folders = config.getAsJsonObject(ConnectionTransferConstants.TAG_FOLDERS);
        if (folders == null) {
            return;
        }
        // Folders are keyed by their leaf name with a "parent" attribute holding the parent's full path
        for (String name : memberNames(folders)) {
            JsonObject folder = asObject(folders.get(name));
            String parent = folder == null ? null : getString(folder, ConnectionTransferConstants.ATTR_PARENT);
            String fullPath = CommonUtils.isEmpty(parent) ? name : parent + "/" + name;
            if (!usedFolders.contains(fullPath)) {
                folders.remove(name);
            }
        }
        if (folders.size() == 0) {
            config.remove(ConnectionTransferConstants.TAG_FOLDERS);
        }
    }

    private static void pruneProfiles(@Nullable JsonObject profiles, @NotNull Set<String> usedProfiles) {
        if (profiles == null) {
            return;
        }
        for (String name : memberNames(profiles)) {
            if (!usedProfiles.contains(name)) {
                profiles.remove(name);
            }
        }
    }

    /**
     * Replaces every {@code <prop>} file path of a network handler with its {@code <prop>.value} content
     * counterpart, so the archive carries the key material instead of a path valid only on this machine.
     */
    @NotNull
    private static List<ReferencedFile> embedReferencedFiles(
        @NotNull JsonObject config,
        @NotNull List<DBPDataSourceContainer> dataSources
    ) {
        List<ReferencedFile> result = new ArrayList<>();
        JsonObject connections = config.getAsJsonObject(ConnectionTransferConstants.TAG_CONNECTIONS);
        if (connections == null) {
            return result;
        }
        for (Map.Entry<String, JsonElement> connectionEntry : connections.entrySet()) {
            JsonObject connection = asObject(connectionEntry.getValue());
            if (connection == null) {
                continue;
            }
            String connectionName = CommonUtils.notEmpty(getString(connection, ConnectionTransferConstants.ATTR_NAME));
            JsonObject configuration = connection.getAsJsonObject(ConnectionTransferConstants.TAG_CONFIGURATION);
            JsonObject handlers = configuration == null
                ? null
                : configuration.getAsJsonObject(ConnectionTransferConstants.TAG_HANDLERS);
            if (handlers == null) {
                continue;
            }
            for (Map.Entry<String, JsonElement> handlerEntry : handlers.entrySet()) {
                JsonObject handler = asObject(handlerEntry.getValue());
                if (handler == null) {
                    continue;
                }
                result.addAll(embedHandlerFiles(connectionName, handler));
            }
        }
        return result;
    }

    @NotNull
    private static List<ReferencedFile> embedHandlerFiles(@NotNull String connectionName, @NotNull JsonObject handler) {
        List<ReferencedFile> result = new ArrayList<>();
        JsonObject properties = handler.getAsJsonObject(ConnectionTransferConstants.TAG_PROPERTIES);
        if (properties == null) {
            return result;
        }
        for (String binaryProp : ConnectionArchiveFileProps.BINARY_FILE_PROPS) {
            String path = getString(properties, binaryProp);
            if (!CommonUtils.isEmpty(path)) {
                result.add(new ReferencedFile(connectionName, binaryProp, path, FileStatus.BINARY));
            }
        }
        for (ConnectionArchiveFileProps.FileProp prop : ConnectionArchiveFileProps.getFileProps()) {
            String path = getString(properties, prop.pathProperty());
            if (CommonUtils.isEmpty(path)) {
                continue;
            }
            String content = readTextFile(path);
            if (content == null) {
                result.add(new ReferencedFile(connectionName, prop.label(), path, FileStatus.MISSING));
                continue;
            }
            // Secure properties live in the "credentials" object when the configuration manager is secure
            JsonObject credentials = handler.getAsJsonObject(ConnectionTransferConstants.TAG_CREDENTIALS);
            if (credentials == null) {
                credentials = new JsonObject();
                handler.add(ConnectionTransferConstants.TAG_CREDENTIALS, credentials);
            }
            credentials.addProperty(prop.valueProperty(), content);
            // The path property takes precedence over the value one - it must go
            properties.remove(prop.pathProperty());
            result.add(new ReferencedFile(connectionName, prop.label(), path, FileStatus.EMBEDDED));
        }
        return result;
    }

    private static boolean isReadableFile(@NotNull String path) {
        try {
            Path filePath = Path.of(path);
            return Files.isRegularFile(filePath) && Files.isReadable(filePath);
        } catch (InvalidPathException e) {
            return false;
        }
    }

    @Nullable
    private static String readTextFile(@NotNull String path) {
        if (!isReadableFile(path)) {
            return null;
        }
        try {
            return Files.readString(Path.of(path), StandardCharsets.UTF_8);
        } catch (IOException | RuntimeException e) {
            log.warn("Cannot read file '" + path + "' referenced by a connection", e);
            return null;
        }
    }

    /** Member names of a JSON object as a detached list, so the object can be modified while iterating. */
    @NotNull
    static List<String> memberNames(@NotNull JsonObject object) {
        List<String> names = new ArrayList<>();
        for (Map.Entry<String, JsonElement> entry : object.entrySet()) {
            names.add(entry.getKey());
        }
        return names;
    }

    @Nullable
    static JsonObject asObject(@Nullable JsonElement element) {
        return element != null && element.isJsonObject() ? element.getAsJsonObject() : null;
    }

    @Nullable
    static String getString(@Nullable JsonObject object, @NotNull String name) {
        if (object == null) {
            return null;
        }
        JsonElement element = object.get(name);
        return element != null && element.isJsonPrimitive() ? element.getAsString() : null;
    }
}
