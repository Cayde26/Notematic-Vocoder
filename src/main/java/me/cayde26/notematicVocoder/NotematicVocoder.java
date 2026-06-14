package me.cayde26.notematicVocoder;

import org.bukkit.plugin.java.JavaPlugin;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public final class NotematicVocoder extends JavaPlugin {
    private SpeechManager speechManager;
    private boolean nonAdminUseEnabled = true;
    
    private final Map<UUID, String> playerVoices = new ConcurrentHashMap<>();
    private final Map<UUID, String> playerLanguages = new ConcurrentHashMap<>();
    
    private String defaultVoice = "female";
    private String defaultLanguage = "en";

    @Override
    public void onEnable() {
        saveDefaultConfig();
        nonAdminUseEnabled = getConfig().getBoolean("non-admin-use-enabled", true);
        defaultVoice = getConfig().getString("default-voice", "female");
        defaultLanguage = getConfig().getString("default-lang", "en");

        speechManager = new SpeechManager(this);
        SpeechCommand speechCommand = new SpeechCommand(this, speechManager);

        if (getCommand("vocoder") != null) {
            getCommand("vocoder").setExecutor(speechCommand);
            getCommand("vocoder").setTabCompleter(speechCommand);
        }

        getLogger().info("Notematic Vocoder Plugin enabled!");
    }

    @Override
    public void onDisable() {
        getLogger().info("Notematic Vocoder Plugin disabled!");
    }

    public boolean isNonAdminUseEnabled() {
        return nonAdminUseEnabled;
    }

    public void setNonAdminUseEnabled(boolean enabled) {
        this.nonAdminUseEnabled = enabled;
        getConfig().set("non-admin-use-enabled", enabled);
        saveConfig();
    }

    public String getPlayerVoice(UUID uuid) {
        return playerVoices.getOrDefault(uuid, defaultVoice);
    }

    public void setPlayerVoice(UUID uuid, String voice) {
        if (voice == null) {
            playerVoices.remove(uuid);
        } else {
            playerVoices.put(uuid, voice.toLowerCase());
        }
    }

    public String getPlayerLanguage(UUID uuid) {
        return playerLanguages.getOrDefault(uuid, defaultLanguage);
    }

    public void setPlayerLanguage(UUID uuid, String langCode) {
        if (langCode == null) {
            playerLanguages.remove(uuid);
        } else {
            playerLanguages.put(uuid, langCode.toLowerCase());
        }
    }

    public String getDefaultVoice() {
        return defaultVoice;
    }

    public void setDefaultVoice(String voice) {
        this.defaultVoice = voice.toLowerCase();
        getConfig().set("default-voice", this.defaultVoice);
        saveConfig();
    }

    public String getDefaultLanguage() {
        return defaultLanguage;
    }

    public void setDefaultLanguage(String langCode) {
        this.defaultLanguage = langCode.toLowerCase();
        getConfig().set("default-lang", this.defaultLanguage);
        saveConfig();
    }
}
