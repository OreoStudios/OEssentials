package fr.elias.oessentials.discord.internal.discordbot;

import fr.elias.oessentials.discord.api.AccountLinks;
import fr.elias.oessentials.shared.Throwables;
import org.bukkit.command.*;
import org.bukkit.entity.Player;

import java.util.List;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.logging.Logger;

public class DiscordLinkCommand implements CommandExecutor, TabCompleter {

    private final DiscordLinkManager linkManager;

    private final Supplier<AccountLinks> botLinks;
    private final Logger log;

    /** @param botLinks the links kept by OreoBot, or {@code null} when this server keeps them itself */
    public DiscordLinkCommand(DiscordLinkManager linkManager, Supplier<AccountLinks> botLinks, Logger log) {
        this.linkManager = linkManager;
        this.botLinks = botLinks;
        this.log = log;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof Player player)) {
            sender.sendMessage("§cThis command can only be used in-game.");
            return true;
        }

        if (args.length == 0) {
            player.sendMessage("§6Discord Linking:");
            player.sendMessage("§e/discord link <code> §7- Link your Discord account");
            player.sendMessage("§e/discord status §7- Check your link status");
            return true;
        }

        switch (args[0].toLowerCase()) {
            case "link" -> {
                if (args.length < 2) {
                    player.sendMessage("§cUsage: /discord link <code>");
                    player.sendMessage("§7Get your code by running §e/mc link §7in Discord.");
                    return true;
                }
                AccountLinks bot = botLinks.get();
                if (bot != null) {
                    String code = args[1].trim().toUpperCase(Locale.ROOT);
                    tell(player, bot.confirm(player.getUniqueId(), player.getName(), code), id -> {
                        if (id == null) {
                            player.sendMessage("§cInvalid or expired code. Use /mc link in Discord to get a new one.");
                            return;
                        }
                        log.info("[Discord] " + player.getName() + " confirmed link (OreoBot) for Discord ID " + id);
                        player.sendMessage("§a✅ Linked! Your Discord nickname will update shortly.");
                    });
                    return true;
                }
                String result = linkManager.confirmLink(player, args[1]);
                player.sendMessage(result);
            }
            case "status" -> {
                AccountLinks bot = botLinks.get();
                if (bot != null) tell(player, bot.linkedTo(player.getUniqueId()), id -> showStatus(player, id));
                else showStatus(player, linkManager.isLinked(player.getUniqueId())
                        ? String.valueOf(linkManager.getLinkedDiscordId(player.getUniqueId())) : null);
            }
            default -> player.sendMessage("§cUnknown subcommand. Use: link, status");
        }
        return true;
    }

    private void showStatus(Player player, String discordId) {
        if (discordId != null) {
            player.sendMessage("§a✔ Your account is linked. Discord ID: §e" + discordId);
        } else {
            player.sendMessage("§7Your account is §cnot linked§7 to Discord.");
            player.sendMessage("§7Use §e/mc link §7in Discord to get a code, then run §e/discord link <code>§7.");
        }
    }

    /** The answer comes later, on another thread; messages may be sent from any. */
    private void tell(Player player, CompletableFuture<String> answer, Consumer<String> show) {
        answer.whenComplete((id, problem) -> {
            if (problem == null) {
                show.accept(id);
                return;
            }
            log.warning("[Discord] OreoBot did not answer about the link of " + player.getName() + ": " + Throwables.describe(problem));
            player.sendMessage("§cThe Discord bot cannot be reached right now. Please try again in a moment.");
        });
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (args.length == 1) {
            return List.of("link", "status").stream()
                    .filter(s -> s.startsWith(args[0].toLowerCase()))
                    .toList();
        }
        return List.of();
    }
}