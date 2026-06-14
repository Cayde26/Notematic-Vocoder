package me.cayde26.notematicVocoder;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import javazoom.jl.converter.Converter;
import me.cayde26.notematicPlayer.NotematicPlayer;
import me.cayde26.notematicPlayer.Song;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

import java.io.File;
import java.io.FileWriter;
import java.io.IOException;
import java.io.InputStream;
import java.io.FileOutputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

public class SpeechManager {
    private final NotematicVocoder plugin;
    private final Gson gson = new GsonBuilder().setPrettyPrinting().create();

    public SpeechManager(NotematicVocoder plugin) {
        this.plugin = plugin;
    }

    /**
     * Processes text input: downloads TTS, decodes to WAV, runs vocoder, saves JSON, and triggers play.
     */
    public void processSpeech(Player player, String prompt) {
        // Run processing asynchronously to avoid blocking the main server thread
        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
            try {
                // Get NotematicPlayer plugin instance
                Plugin playerPlugin = Bukkit.getPluginManager().getPlugin("NotematicPlayer");
                if (playerPlugin == null || !playerPlugin.isEnabled()) {
                    player.sendMessage("§cError: NotematicPlayer plugin is not enabled on this server.");
                    return;
                }
                NotematicPlayer notematicPlayer = (NotematicPlayer) playerPlugin;

                File privateFolder = new File(notematicPlayer.getDataFolder(), "songs/private");
                if (!privateFolder.exists()) {
                    privateFolder.mkdirs();
                }

                // Retrieve player settings
                String voice = plugin.getPlayerVoice(player.getUniqueId());
                String lang = plugin.getPlayerLanguage(player.getUniqueId());

                // Determine name and filename
                String sanitizedName = sanitizePromptToName(prompt);
                String fileName = "speech_" + voice + "_" + lang + "_" + sanitizedName + "_" + getPromptHash(prompt) + ".json";
                File jsonFile = new File(privateFolder, fileName);

                if (jsonFile.exists()) {
                    plugin.getLogger().info("Found existing vocoded speech file: " + fileName + ". Reusing.");
                    // Update last modified time so it is treated as fresh
                    jsonFile.setLastModified(System.currentTimeMillis());
                    playSongFile(jsonFile, notematicPlayer, player, prompt);
                    return;
                }

                player.sendMessage("§aProcessing speech...");
                plugin.getLogger().info("Generating vocoded speech (" + voice + ", " + lang + ") for prompt: '" + prompt + "' -> File: " + fileName);

                // 1. Split prompt into chunks of at most 180 characters to prevent API 400 errors
                List<String> textChunks = splitTextIntoChunks(prompt, 180);
                plugin.getLogger().info("Split prompt into " + textChunks.size() + " chunks for TTS processing.");

                File dataFolder = plugin.getDataFolder();
                if (!dataFolder.exists()) {
                    dataFolder.mkdirs();
                }

                List<float[]> allSamples = new ArrayList<>();
                float sampleRate = 22050f;
                boolean sampleRateSet = false;
                Converter converter = new Converter();

                for (int i = 0; i < textChunks.size(); i++) {
                    String chunk = textChunks.get(i);
                    File chunkMp3 = new File(dataFolder, "temp_speech_chunk_" + i + ".mp3");
                    File chunkWav = new File(dataFolder, "temp_speech_chunk_" + i + ".wav");

                    String encodedText = URLEncoder.encode(chunk, StandardCharsets.UTF_8.toString());
                    String ttsUrl = "https://translate.google.com/translate_tts?ie=UTF-8&tl=" + lang + "&client=tw-ob&q=" + encodedText;

                    downloadFile(ttsUrl, chunkMp3);

                    if (chunkMp3.length() == 0) {
                        throw new IOException("Downloaded TTS chunk " + i + " is empty.");
                    }

                    if (chunkWav.exists()) {
                        chunkWav.delete();
                    }

                    converter.convert(chunkMp3.getAbsolutePath(), chunkWav.getAbsolutePath());
                    chunkMp3.delete(); // Delete temp MP3

                    // Read sample rate from first chunk's WAV header
                    if (!sampleRateSet) {
                        try (javax.sound.sampled.AudioInputStream tempAis = javax.sound.sampled.AudioSystem.getAudioInputStream(chunkWav)) {
                            sampleRate = tempAis.getFormat().getSampleRate();
                            sampleRateSet = true;
                        } catch (Exception e) {
                            // Fallback
                        }
                    }

                    // Read float samples from WAV
                    float[] chunkSamples = SpeechVocoder.readWav(chunkWav);
                    allSamples.add(chunkSamples);

                    chunkWav.delete(); // Delete temp WAV
                }

                // Concatenate all float sample arrays
                int totalSamplesLength = 0;
                for (float[] chunkSamples : allSamples) {
                    totalSamplesLength += chunkSamples.length;
                }

                float[] samples = new float[totalSamplesLength];
                int destPos = 0;
                for (float[] chunkSamples : allSamples) {
                    System.arraycopy(chunkSamples, 0, samples, destPos, chunkSamples.length);
                    destPos += chunkSamples.length;
                }

                SpeechVocoder.SongData songData = SpeechVocoder.vocode(samples, sampleRate, voice);

                // 4. Save JSON file to NotematicPlayer private folder
                try (FileWriter writer = new FileWriter(jsonFile)) {
                    gson.toJson(songData, writer);
                }

                // 5. Clean up old speech files (max 5)
                cleanupSpeechFiles(privateFolder);

                // 6. Play the song using NotematicPlayer API on the server tick thread
                playSongFile(jsonFile, notematicPlayer, player, prompt);

            } catch (Exception e) {
                player.sendMessage("§cError generating speech: " + e.getMessage());
                plugin.getLogger().severe("Vocoder error: " + e.getMessage());
                e.printStackTrace();
            }
        });
    }

    /**
     * Plays a generated song JSON file using the NotematicPlayer API via reflection.
     */
    private void playSongFile(File jsonFile, NotematicPlayer notematicPlayer, Player player, String prompt) {
        Bukkit.getScheduler().runTask(plugin, () -> {
            try {
                // Parse the song using the public SongParser in NotematicPlayer
                Song song = me.cayde26.notematicPlayer.SongParser.parseSong(jsonFile);
                song.setPrivate(false);

                // Access the private songManager field in NotematicPlayer using reflection
                java.lang.reflect.Field songManagerField = NotematicPlayer.class.getDeclaredField("songManager");
                songManagerField.setAccessible(true);
                Object songManager = songManagerField.get(notematicPlayer);

                // Access the private songs map field in SongManager using reflection
                java.lang.reflect.Field songsField = songManager.getClass().getDeclaredField("songs");
                songsField.setAccessible(true);
                @SuppressWarnings("unchecked")
                java.util.Map<String, Song> songsMap = (java.util.Map<String, Song>) songsField.get(songManager);

                // Register the song dynamically
                songsMap.put(song.getName().toLowerCase(), song);
                
                // Play the song for the player (non-positional so they hear voice clearly)
                notematicPlayer.playSong(player, song.getName(), false, false);
                player.sendMessage("§aPlaying speech: §f\"" + prompt + "\"");
            } catch (Exception e) {
                player.sendMessage("§cError loading/playing speech song: " + e.getMessage());
                plugin.getLogger().severe("Failed to play dynamic song: " + e.getMessage());
                e.printStackTrace();
            }
        });
    }

    /**
     * Downloads file from URL to target file.
     */
    private void downloadFile(String urlStr, File targetFile) throws IOException {
        try {
            URL url = new URI(urlStr).toURL();
            HttpURLConnection conn = (HttpURLConnection) url.openConnection();
            conn.setRequestMethod("GET");
            conn.setRequestProperty("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36");
            conn.setConnectTimeout(10000);
            conn.setReadTimeout(10000);

            int responseCode = conn.getResponseCode();
            if (responseCode != HttpURLConnection.HTTP_OK) {
                throw new IOException("HTTP error code: " + responseCode);
            }

            try (InputStream in = conn.getInputStream();
                 FileOutputStream out = new FileOutputStream(targetFile)) {
                byte[] buffer = new byte[4096];
                int bytesRead;
                while ((bytesRead = in.read(buffer)) != -1) {
                    out.write(buffer, 0, bytesRead);
                }
            }
        } catch (Exception e) {
            throw new IOException("Failed to download TTS file: " + e.getMessage(), e);
        }
    }

    /**
     * Keeps at most 5 speech JSON files in the private songs folder, deleting the oldest.
     */
    private void cleanupSpeechFiles(File privateFolder) {
        File[] files = privateFolder.listFiles((dir, name) -> name.startsWith("speech_") && name.endsWith(".json"));
        if (files == null || files.length <= 5) {
            return;
        }

        List<File> speechFiles = new ArrayList<>(List.of(files));
        // Sort ascending by last modified (oldest first)
        speechFiles.sort(Comparator.comparingLong(File::lastModified));

        int toDelete = speechFiles.size() - 5;
        for (int i = 0; i < toDelete; i++) {
            File f = speechFiles.get(i);
            if (f.delete()) {
                plugin.getLogger().info("Pruned old temp speech file: " + f.getName());
            } else {
                plugin.getLogger().warning("Failed to delete old temp speech file: " + f.getName());
            }
        }
    }

    /**
     * Sanitizes prompt to create a clean filename string based on the first few words.
     */
    private String sanitizePromptToName(String prompt) {
        if (prompt == null || prompt.trim().isEmpty()) {
            return "temp";
        }

        // Split into words by whitespace
        String[] words = prompt.trim().split("\\s+");
        StringBuilder sb = new StringBuilder();
        int wordsToUse = Math.min(3, words.length);
        
        for (int i = 0; i < wordsToUse; i++) {
            if (i > 0) {
                sb.append("_");
            }
            sb.append(words[i]);
        }

        // Strip non-alphanumeric/non-underscore characters
        String name = sb.toString().toLowerCase().replaceAll("[^a-z0-9_]", "");
        if (name.isEmpty()) {
            return "temp";
        }
        return name;
    }

    /**
     * Splits a text string into chunks of at most maxLength characters, splitting at word boundaries.
     */
    private List<String> splitTextIntoChunks(String text, int maxLength) {
        List<String> chunks = new ArrayList<>();
        if (text == null || text.isEmpty()) {
            return chunks;
        }
        
        if (text.length() <= maxLength) {
            chunks.add(text);
            return chunks;
        }

        String[] words = text.split("\\s+");
        StringBuilder currentChunk = new StringBuilder();

        for (String word : words) {
            if (currentChunk.length() + word.length() + 1 > maxLength) {
                if (currentChunk.length() > 0) {
                    chunks.add(currentChunk.toString().trim());
                    currentChunk = new StringBuilder();
                }
                
                if (word.length() > maxLength) {
                    int index = 0;
                    while (index < word.length()) {
                        int end = Math.min(index + maxLength, word.length());
                        chunks.add(word.substring(index, end));
                        index += maxLength;
                    }
                    continue;
                }
            }
            
            if (currentChunk.length() > 0) {
                currentChunk.append(" ");
            }
            currentChunk.append(word);
        }

        if (currentChunk.length() > 0) {
            chunks.add(currentChunk.toString().trim());
        }

        return chunks;
    }

    /**
     * Generates a unique MD5 hash for a given prompt to prevent cache collisions.
     */
    private String getPromptHash(String prompt) {
        try {
            MessageDigest digest = MessageDigest.getInstance("MD5");
            byte[] hash = digest.digest(prompt.getBytes(StandardCharsets.UTF_8));
            StringBuilder hexString = new StringBuilder();
            for (byte b : hash) {
                String hex = Integer.toHexString(0xff & b);
                if (hex.length() == 1) hexString.append('0');
                hexString.append(hex);
            }
            return hexString.toString();
        } catch (Exception e) {
            // Fallback to absolute hashCode hex string
            return Integer.toHexString(Math.abs(prompt.hashCode()));
        }
    }
}
