package com.cupboard.config;

import com.cupboard.Cupboard;
import com.cupboard.compat.ClientConfigCompat;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import net.fabricmc.loader.api.FabricLoader;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.TimeUnit;

public class CupboardConfig<C extends ICommonConfig>
{

    private static final Set<CupboardConfig>         allConfigs     = new HashSet<>();
    private static       WatchService                watchService   = null;
    private static final Map<String, CupboardConfig> watchedConfigs = new HashMap<>();
    private final static Map<CupboardConfig, Integer> scheuledReloads = new HashMap<>();
    private static long                        lastUpdate     = 0;

    private static boolean initializedALl = false;

    /**
     * Loads all registered configs
     */
    public static void initloadAll()
    {
        if (!initializedALl)
        {
            return;
        }

        for (CupboardConfig config : CupboardConfig.allConfigs)
        {
            config.getCommonConfig();
            if (Cupboard.IS_CLIENT_OR_INTEGRATED)
            {
                ClientConfigCompat.initCompat(config);
            }
        }
        initializedALl = true;
    }

    /**
     * Registers the given config and adds a watch entry
     *
     * @param config
     */
    private static void registerConfig(final CupboardConfig config)
    {
        if (!allConfigs.contains(config))
        {
            allConfigs.add(config);
            try
            {
                final WatchService watchService = getWatchService();
                if (watchService != null)
                {
                    config.configPath.getParent().register(getWatchService(), StandardWatchEventKinds.ENTRY_MODIFY);
                    watchedConfigs.put(config.filename, config);
                }
            }
            catch (Exception e)
            {
                Cupboard.LOGGER.warn("Failed to register config path to file watcher", e);
            }
        }
    }

    /**
     * Get watch service
     *
     * @return
     */
    private static WatchService getWatchService()
    {
        if (watchService == null)
        {
            try
            {
                watchService = FileSystems.getDefault().newWatchService();
            }
            catch (Throwable e)
            {
                Cupboard.LOGGER.warn("Failed to create config file watcher", e);
            }
        }

        return watchService;
    }

    /**
     * Polls the watch server for changes once a second
     */
    public static void pollConfigs()
    {
        if (System.currentTimeMillis() - lastUpdate > 1000)
        {
            lastUpdate = System.currentTimeMillis();
        }
        else
        {
            return;
        }

        WatchKey watchKey = getWatchService().poll();
        if (watchKey != null)
        {
            for (WatchEvent<?> event : watchKey.pollEvents())
            {
                if (event.kind() == StandardWatchEventKinds.ENTRY_MODIFY)
                {

                    final CupboardConfig config = watchedConfigs.get(event.context().toString());
                    if (config != null)
                    {
                        if (config.saveCounter > 0)
                        {
                            config.saveCounter = 0;
                        }
                        else
                        {
                            // schedule reload to happen in 7sec, or refresh existing to 7s
                            scheuledReloads.put(config, 7);
                        }
                    }
                }
            }
            watchKey.reset();
        }

        for (final Iterator<Map.Entry<CupboardConfig, Integer>> iterator = scheuledReloads.entrySet().iterator(); iterator.hasNext(); )
        {
            Map.Entry<CupboardConfig, Integer> entry = iterator.next();
            if (entry.getValue() > 0)
            {
                entry.setValue(entry.getValue() - 1);
            }
            else
            {
                iterator.remove();
                entry.getKey().load(false);
            }
        }
    }

    /**
     * Loaded everywhere, not synced
     */
    private final C commonConfig;
    private final String filename;
    private       int    loaded = 0;
    private       int    saveCounter = 0;
    private final Path   configPath;
    private JsonObject previousData = null;

    /**
     * Loaded clientside, not synced
     */
    final static Gson gson = new GsonBuilder().setPrettyPrinting().setLenient().disableHtmlEscaping().create();

    /**
     * Builds configuration tree.
     */
    public CupboardConfig(final String filename, final C commonConfig) {
        this.commonConfig = commonConfig;
        this.filename = filename.replace(".json","")+".json";
        configPath = FabricLoader.getInstance().getConfigDir().normalize().resolve(this.filename);
        registerConfig(this);
    }

    public void load()
    {
        load(true);
    }

    /**
     * Loads the config from file
     */
    public void load(boolean manualReload)
    {
        loaded++;
        final File config = configPath.toFile();

        if (!config.exists()) {
            Cupboard.LOGGER.warn("Config " + filename + " not found, recreating default");
            if (loaded < 3 && manualReload)
            {
                save();
                load();
            }
        }
        else
        {

            JsonObject jsonFileData = null;
            try (BufferedReader reader = Files.newBufferedReader(configPath))
            {

                jsonFileData = gson.fromJson(reader, JsonObject.class);
                if (!manualReload && previousData != null && previousData.equals(jsonFileData))
                {
                    return;
                }

                previousData = jsonFileData;
                commonConfig.deserialize(jsonFileData);
                Cupboard.LOGGER.info("Loaded config for: " + filename);
                if (Cupboard.IS_CLIENT_OR_INTEGRATED && initializedALl)
                {
                    ClientConfigCompat.onLoad(this);
                }
            }
            catch (Exception e)
            {

                if (jsonFileData != null)
                {
                    final JsonObject defaultConfig = commonConfig.serialize();

                    // Add missing to json file data and re-try
                    for (final Map.Entry<String, JsonElement> defaultEntry : defaultConfig.asMap().entrySet())
                    {
                        if (!jsonFileData.has(defaultEntry.getKey()))
                        {
                            jsonFileData.add(defaultEntry.getKey(), defaultEntry.getValue());
                        }
                    }

                    try
                    {
                        commonConfig.deserialize(jsonFileData);
                        save();
                        Cupboard.LOGGER.info("Loaded config for: " + filename);
                        return;
                    }
                    catch (Exception exception)
                    {

                    }
                }

                Cupboard.LOGGER.error("Could not read config " + filename + " from:" + configPath, e);

                if (loaded < 3 && manualReload)
                {
                    save();
                    load();
                }
            }
        }
    }

    /**
     * Saves the config to file
     */
    public void save()
    {
        saveCounter++;
        try
        {
            writeConfig(commonConfig.serialize());
        }
        catch (Throwable e)
        {
            Cupboard.LOGGER.error("Could not write config " + filename + " to:" + configPath, e);
        }
    }

    private void writeConfig(JsonObject json) throws IOException
    {
        String prettyJson = gson.toJson(json);

        StringBuilder result = new StringBuilder();

        boolean previousDesc = false;
        boolean endsWithCommata = false;
        for (String line : prettyJson.split("\\R"))
        {
            String trimmed = line.trim();
            if (trimmed.startsWith("\"desc") && trimmed.matches("^\"desc[^\"]{0,15}\"\\s*:.*"))
            {
                String indent = line.substring(0, line.indexOf('"'));
                String property = trimmed;

                if (property.endsWith(","))
                {
                    property = property.substring(0, property.length() - 1);
                }

                JsonObject descObject = gson.fromJson(
                    "{" + property + "}",
                    JsonObject.class
                );

                Map.Entry<String, JsonElement> descEntry =
                    descObject.entrySet().iterator().next();

                String description = descEntry.getValue().getAsString();

                if (previousDesc || endsWithCommata)
                {
                    result.append(System.lineSeparator());
                }

                int defaultIndex = description.lastIndexOf("Default");
                defaultIndex = Math.max(defaultIndex, description.lastIndexOf("default"));
                if (defaultIndex != -1)
                {
                    description = description.substring(0, defaultIndex) + description.substring(defaultIndex).replace("Default", "\nDefault").replace("default", "\nDefault");
                }
                List<String> lines = new ArrayList<>();
                for (String descLine : description.split("\\R", -1))
                {
                    lines.addAll(splitLongDesc(descLine, new ArrayList<String>()));
                }

                for (String descLine : lines)
                {
                    result.append(indent)
                        .append("// ")
                        .append(descLine)
                        .append(System.lineSeparator());
                }

                previousDesc = true;
            }
            else
            {
                previousDesc = false;
                endsWithCommata = false;
                result.append(line)
                    .append(System.lineSeparator());
                if (line.endsWith("},"))
                {
                    result.append(System.lineSeparator());
                }
                else
                {
                    endsWithCommata = line.endsWith(",");
                }
            }
        }

        Files.writeString(configPath, result.toString());
    }

    private List<String> splitLongDesc(final String descLine, final ArrayList<String> lines)
    {
        if (descLine.length() > 100)
        {
            final String fullLine = descLine.substring(0, 80) + descLine.substring(80).replaceFirst("((?<!latest)(?<!e\\.g)\\.(?!g\\.)|,)\\h*", "$1\n");
            String[] split = fullLine.split("\\R");
            for (int i = 0; i < split.length; i++)
            {
                final String splitString = split[i];
                if (i == 0)
                {
                    lines.add(splitString);
                }
                else
                {
                    // If the split-off line is too short, merge it again
                    if (splitString.length() < 20)
                    {
                        int lastIndex = lines.size() - 1;
                        final String mergedLine = lines.get(lastIndex) + " " + splitString;
                        lines.remove(lastIndex);
                        lines.add(mergedLine);
                    }
                    else
                    {
                        splitLongDesc(splitString, lines);
                    }
                }
            }
        }
        else
        {
            lines.add(descLine);
        }

        return lines;
    }

    public C getCommonConfig()
    {
        if (loaded == 0)
        {
            load();
        }

        return commonConfig;
    }

    @Override
    public boolean equals(Object o)
    {
        if (this == o)
        {
            return true;
        }
        if (o == null || getClass() != o.getClass())
        {
            return false;
        }
        final CupboardConfig<?> config = (CupboardConfig<?>) o;
        return Objects.equals(configPath, config.configPath);
    }

    @Override
    public int hashCode()
    {
        return configPath.hashCode();
    }

    public String getFilename()
    {
        return filename;
    }

    public Path getPath()
    {
        return configPath;
    }
}
