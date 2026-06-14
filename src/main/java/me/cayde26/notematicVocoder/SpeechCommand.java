package me.cayde26.notematicVocoder;

import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Collections;
import java.util.List;

public class SpeechCommand implements CommandExecutor, TabCompleter {
    private final NotematicVocoder plugin;
    private final SpeechManager speechManager;

    public SpeechCommand(NotematicVocoder plugin, SpeechManager speechManager) {
        this.plugin = plugin;
        this.speechManager = speechManager;
    }

    @Override
    public boolean onCommand(@NotNull CommandSender sender, @NotNull Command command, @NotNull String label, @NotNull String[] args) {
        if (!(sender instanceof Player player)) {
            sender.sendMessage("§cOnly players can run this command.");
            return true;
        }

        boolean isAdmin = player.hasPermission("notematicvocoder.admin") || player.isOp();

        // Settings command handler
        if (args.length >= 1 && args[0].equalsIgnoreCase("settings")) {
            if (args.length == 1) {
                // View settings
                String voice = plugin.getPlayerVoice(player.getUniqueId());
                String lang = plugin.getPlayerLanguage(player.getUniqueId());
                String defVoice = plugin.getDefaultVoice();
                String defLang = plugin.getDefaultLanguage();

                player.sendMessage("§a§lNotematic Vocoder Settings:");
                player.sendMessage(" §7Your Voice: §e" + voice);
                player.sendMessage(" §7Your Language Code: §e" + lang);
                player.sendMessage(" §7Global Default Voice: §e" + defVoice);
                player.sendMessage(" §7Global Default Language Code: §e" + defLang);
                player.sendMessage("§aTo change settings: §f/" + label + " settings <voice|language> <value>");
                if (isAdmin) {
                    player.sendMessage("§aTo change defaults: §f/" + label + " settings <default-voice|default-language> <value>");
                }
                return true;
            }

            String sub = args[1].toLowerCase();
            boolean isDefault = sub.startsWith("default-");
            String key = isDefault ? sub.substring(8) : sub;
            if (key.equals("lang")) key = "language";

            if (!key.equals("voice") && !key.equals("language")) {
                player.sendMessage("§cUnknown settings option. Type §f/" + label + " settings§c to view options.");
                return true;
            }

            if (isDefault && !isAdmin) {
                player.sendMessage("§cYou do not have permission to change global defaults.");
                return true;
            }

            if (args.length < 3) {
                player.sendMessage("§cUsage: /" + label + " settings " + sub + " <value>");
                return true;
            }

            String val = args[2].toLowerCase();
            if (key.equals("voice")) {
                if (!val.equals("male") && !val.equals("female")) {
                    player.sendMessage("§cVoice must be 'male' or 'female'.");
                    return true;
                }
                if (isDefault) {
                    plugin.setDefaultVoice(val);
                    player.sendMessage("§aGlobal default voice has been updated to: §e" + val);
                } else {
                    plugin.setPlayerVoice(player.getUniqueId(), val);
                    player.sendMessage("§aYour voice preference has been updated to: §e" + val);
                }
            } else { // language
                if (val.length() < 2 || val.length() > 8) {
                    player.sendMessage("§cPlease enter a valid language/accent code (e.g. en, en-AU, es, fr).");
                    return true;
                }
                if (isDefault) {
                    plugin.setDefaultLanguage(val);
                    player.sendMessage("§aGlobal default language has been updated to: §e" + val);
                } else {
                    plugin.setPlayerLanguage(player.getUniqueId(), val);
                    player.sendMessage("§aYour language pronunciation has been updated to: §e" + val);
                }
            }
            return true;
        }

        // Admin toggle command handler
        if (args.length == 1 && args[0].equalsIgnoreCase("toggle") && isAdmin) {
            boolean current = plugin.isNonAdminUseEnabled();
            plugin.setNonAdminUseEnabled(!current);
            player.sendMessage("§aNon-admin usage of /" + label + " has been " + (!current ? "§eenabled" : "§cdisabled") + "§a.");
            return true;
        }

        // Check if non-admin usage is disabled and the sender is not an admin
        if (!isAdmin && !plugin.isNonAdminUseEnabled()) {
            player.sendMessage("§cUsage of /" + label + " is currently restricted to admins only.");
            return true;
        }

        // Standard command permission check
        if (!player.hasPermission("notematicvocoder.use")) {
            player.sendMessage("§cYou do not have permission to use this command.");
            return true;
        }

        if (args.length == 0) {
            player.sendMessage("§cUsage: /" + label + " <prompt> or /" + label + " settings");
            return true;
        }

        // Join arguments to reconstruct the prompt string
        String prompt = String.join(" ", args);
        speechManager.processSpeech(player, prompt);

        return true;
    }

    @Override
    public @Nullable List<String> onTabComplete(@NotNull CommandSender sender, @NotNull Command command, @NotNull String alias, @NotNull String[] args) {
        List<String> completions = new java.util.ArrayList<>();
        boolean isAdmin = sender.hasPermission("notematicvocoder.admin") || sender.isOp();

        if (args.length == 1) {
            completions.add("<prompt>");
            completions.add("settings");
            if (isAdmin) {
                completions.add("toggle");
            }
            String currentArg = args[0].toLowerCase();
            completions.removeIf(s -> !s.toLowerCase().startsWith(currentArg));
            return completions;
        }

        if (args.length == 2 && args[0].equalsIgnoreCase("settings")) {
            completions.add("voice");
            completions.add("language");
            if (isAdmin) {
                completions.add("default-voice");
                completions.add("default-language");
            }
            String currentArg = args[1].toLowerCase();
            completions.removeIf(s -> !s.toLowerCase().startsWith(currentArg));
            return completions;
        }

        if (args.length == 3 && args[0].equalsIgnoreCase("settings")) {
            String sub = args[1].toLowerCase();
            boolean isDefault = sub.startsWith("default-");
            String key = isDefault ? sub.substring(8) : sub;
            if (key.equals("lang")) key = "language";

            if (key.equals("voice")) {
                completions.add("female");
                completions.add("male");
            } else if (key.equals("language")) {
                completions.addAll(List.of("en", "en-us", "en-gb", "en-au", "en-in", "es", "fr", "de", "ja", "zh", "it", "pt", "ru", "ko"));
            }
            String currentArg = args[2].toLowerCase();
            completions.removeIf(s -> !s.toLowerCase().startsWith(currentArg));
            return completions;
        }
        return Collections.emptyList();
    }
}

