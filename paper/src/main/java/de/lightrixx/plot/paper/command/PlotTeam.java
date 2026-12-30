package de.lightrixx.plot.paper.command;

import de.lightrixx.plot.model.*;
import de.lightrixx.plot.paper.PlotBerechtigungen;
import de.lightrixx.plot.paper.PlotEinstellungen;
import de.lightrixx.plot.paper.gui.PlotMenue;
import de.lightrixx.plot.paper.world.PlotWelt;
import de.lightrixx.plot.service.PlotDienst;
import de.lightrixx.plot.service.WettbewerbDienst;
import io.papermc.paper.event.player.AsyncChatEvent;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import org.bukkit.entity.Player;
import org.bukkit.event.*;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;

public final class PlotTeam implements Listener {
    private final JavaPlugin plugin;
    private final PlotDienst plots;
    private final PlotWelt welt;
    private final WettbewerbDienst wettbewerbe;
    private final PlotAuftraege auftraege;
    private final PlotMenue menue;
    private final Map<UUID, Einladung> einladungen = new HashMap<>();
    private final Map<UUID, Kanal> kanaele = new ConcurrentHashMap<>();
    private final Map<UUID, Regelvorschau> vorschauen = new HashMap<>();
    private record Regelvorschau(Plot plot, String befehl, Map<String, Boolean> regeln, long ende) { }
    private record Einladung(Plot plot, UUID von, Plot.RollenAktion rolle, long dauer, long ende, int limit) { }
    private record Kanal(PlotId id, UUID besitzer, boolean team) { }

    public PlotTeam(JavaPlugin plugin, PlotDienst plots, PlotWelt welt, WettbewerbDienst wettbewerbe,
                    PlotAuftraege auftraege, PlotMenue menue) {
        this.plugin = plugin;
        this.plots = plots;
        this.welt = welt;
        this.wettbewerbe = wettbewerbe;
        this.auftraege = auftraege;
        this.menue = menue;
    }

    private static int seite(String[] a) {
        return a.length == 2 && a[1].matches("[1-9][0-9]{0,5}") ? Integer.parseInt(a[1]) - 1 : 0;
    }

    static long dauer(String text) {
        if (!text.matches("[1-9][0-9]{0,5}[mhd]")) throw new IllegalArgumentException();
        long zeit = Long.parseLong(text.substring(0, text.length() - 1)) * switch (text.charAt(text.length() - 1)) {
            case 'd' -> 86400000L;
            case 'h' -> 3600000L;
            default -> 60000L;
        };
        if (zeit > 365L * 86400000) throw new IllegalArgumentException();
        return zeit;
    }

    private static String name(UUID id) {
        return Objects.requireNonNullElse(org.bukkit.Bukkit.getOfflinePlayer(id).getName(), id.toString());
    }

    public static String rolle(Plot plot, UUID id) {
        var r = plot.rechte();
        if (plot.besitzer().equals(id)) return "Besitzer";
        if (r.gebannt().contains(id)) return "Gesperrt";
        var rollen = new ArrayList<String>();
        if (r.verwalter().contains(id)) rollen.add("Verwalter");
        if (r.trusted().contains(id)) rollen.add("Vertrauter");
        if (r.bauhelfer().contains(id)) rollen.add("Bauhelfer");
        if (r.lager().contains(id)) rollen.add("Lager");
        if (r.gaeste().contains(id)) rollen.add("Gast");
        return rollen.isEmpty() ? "Besucher" : String.join(", ", rollen);
    }

    public void befehl(Player s, String[] a, Function<String, Optional<UUID>> suche) {
        UUID id = s.getUniqueId();
        var config = welt.konfiguration();
        var hier = welt.plotBei(s.getLocation()).flatMap(plots::finden).filter(p -> !p.zensiert());
        if (a[0].equals("settings")) {
            if (a.length == 2) PlotEinstellungen.wechseln(s, a[1]);
            menue.einstellungen(s);
            return;
        }
        if (a[0].equals("chat") && a.length == 2 && a[1].equalsIgnoreCase("off")) {
            kanaele.remove(id);
            s.sendMessage(Component.text("Plot-Chat aus."));
            return;
        }
        if (a[0].equals("shared")) {
            menue.geteilt(s, seite(a));
            return;
        }
        if (a[0].equals("join")) {
            var angebot = einladungen.remove(id);
            if (angebot != null && config.aktiv("general.team.einladungen") && angebot.ende > System.currentTimeMillis()
                    && angebot.plot.id().toString().equals(a[1]) && angebot.plot.verwaltet(angebot.von)) {
                aendern(s, angebot.plot, angebot.von, id, angebot.rolle, angebot.dauer, angebot.limit);
            } else s.sendMessage(Component.text("Einladung fehlt oder ist abgelaufen."));
            return;
        }
        if (hier.isEmpty()) {
            s.sendMessage(Component.text("Hier ist kein zugängliches Grundstück. Wege und freie Flächen sind geschützt."));
            return;
        }
        Plot plot = hier.get();
        if (!PlotBerechtigungen.darfBetreten(s, plot, welt.konfiguration())) {
            s.sendMessage(Component.text("Kein Zutritt."));
            return;
        }
        if (a[0].equals("chat")) {
            if (!config.aktiv("general.team.chat")) {
                s.sendMessage(Component.text("Plot-Chat ist deaktiviert."));
                return;
            }
            boolean team = a.length > 1 && a[1].equalsIgnoreCase("team");
            var kanal = new Kanal(plot.id(), plot.besitzer(), team);
            int start = team ? 2 : 1;
            if (team && !plot.besitzer().equals(id) && !plot.rechte().mitglied(id)) {
                s.sendMessage(Component.text("Nur Mitglieder können den Teamchat benutzen."));
            } else if (a.length > start && !(a.length == 2 && a[1].equalsIgnoreCase("on"))) {
                senden(s, kanal, Component.text(String.join(" ", Arrays.copyOfRange(a, start, a.length))));
            } else if (a.length == 1 && kanaele.remove(id) != null) s.sendMessage(Component.text("Plot-Chat aus."));
            else {
                kanaele.put(id, kanal);
                s.sendMessage(Component.text((team ? "Teamchat" : "Lokaler Chat") + " an. Ausschalten mit /sp chat off."));
            }
            return;
        }
        if (a[0].equals("check")) {
            boolean online = plugin.getServer().getPlayer(plot.besitzer()) != null;
            boolean bauen = plot.darfBauen(id, online) || PlotBerechtigungen.bypassAktiv(s, "build");
            String grund = welt.gesperrt(s.getLocation()) ? "Weltauftrag" : wettbewerbe.gesperrt(plot.id()) ? "Wettbewerbssperre"
                    : !PlotBerechtigungen.modusErlaubt(s, s.getGameMode()) ? "Survival erforderlich"
                    : bauen ? "erlaubt" : plot.rechte().bauhelfer().contains(id) && !online
                    ? "Besitzer offline" : "kein Baurecht";
            s.sendMessage(Component.text(plot.id() + " · " + name(plot.besitzer()) + " · " + rolle(plot, id)
                    + " · Bauen " + grund + " · Lagerrolle " + (plot.darfLagerNutzen(id, online) ? "ja" : "nein")));
            return;
        }
        if (a[0].equals("leave")) {
            if (!plot.rechte().mitglied(id)) s.sendMessage(Component.text("Du bist hier kein Mitglied."));
            else aendern(s, plot, id, id, Plot.RollenAktion.LEAVE, 0, 0);
            return;
        }
        if (!s.hasPermission("simpleplots.manage") || !plot.verwaltet(id) || wettbewerbe.gesperrt(plot.id())) {
            s.sendMessage(Component.text("Keine Verwaltung möglich."));
            return;
        }
        try {
            if (a[0].equals("flag")) {
                flag(s, plot, a);
                return;
            }
            if (a[0].equals("members")) {
                menue.team(s, plot, seite(a));
                return;
            }
            UUID ziel = suche.apply(a[1]).orElseThrow(IllegalArgumentException::new);
            if (a[0].equals("member")) {
                s.sendMessage(Component.text(name(ziel) + " · " + rolle(plot, ziel)));
                plot.rechte().fristen().forEach((key, ende) -> {
                    if (key.endsWith(":" + ziel)) s.sendMessage(Component.text(key.split(":")[0] + " bis " + java.time.Instant.ofEpochMilli(ende)));
                });
                return;
            }
            boolean invite = a[0].equals("invite");
            String befehl = invite ? a.length >= 3 ? a[2] : "guest" : a[0];
            if (invite && !Set.of("guest", "add", "trust", "storage").contains(befehl)) throw new IllegalArgumentException();
            var aktion = Plot.RollenAktion.valueOf(switch (befehl) {
                case "ban" -> "DENY";
                case "unban" -> "UNDENY";
                default -> befehl.toUpperCase(Locale.ROOT);
            });
            int index = invite ? 3 : 2;
            long zeit = a.length > index ? dauer(a[index]) : 0;
            int limit = PlotBerechtigungen.limit(s, "members.", config.zahl("general.team.mitglieder-limit"));
            if (invite) {
                var online = plugin.getServer().getPlayer(ziel);
                if (!config.aktiv("general.team.einladungen") || online == null || !s.canSee(online)
                        || id.equals(ziel) || plot.rechte().gebannt().contains(ziel)
                        || PlotEinstellungen.wert(online, "einladungen").equals("aus")) throw new IllegalArgumentException();
                einladungen.values().removeIf(e -> e.ende <= System.currentTimeMillis());
                einladungen.put(ziel, new Einladung(plot, id, aktion, zeit, System.currentTimeMillis() + 120000, limit));
                online.sendMessage(Component.text(s.getName() + " lädt dich auf " + plot.id() + " ein (" + befehl + "). [Annehmen]")
                        .clickEvent(ClickEvent.runCommand("/sp in " + config.weltname() + " join " + plot.id())));
                s.sendMessage(Component.text("Einladung für zwei Minuten verschickt."));
            } else aendern(s, plot, id, ziel, aktion, zeit, limit);
        } catch (IllegalArgumentException fehler) {
            s.sendMessage(Component.text("Prüfe Spieler, Regel oder Dauer (z. B. 30m, 2h, 7d)."));
        }
    }

    private void aendern(Player s, Plot plot, UUID von, UUID ziel, Plot.RollenAktion aktion, long dauer, int limit) {
        boolean chef = von.equals(plot.besitzer());
        boolean austritt = aktion == Plot.RollenAktion.LEAVE && von.equals(ziel);
        var r = plot.rechte();
        if (ziel.equals(plot.besitzer()) || !austritt && (!plot.verwaltet(von)
                || !chef && (r.verwalter().contains(ziel) || aktion == Plot.RollenAktion.MANAGER || aktion == Plot.RollenAktion.UNMANAGER))) {
            s.sendMessage(Component.text("Diese Rolle darfst du nicht ändern."));
            return;
        }
        var neu = r.mitRolle(ziel, aktion, dauer == 0 ? 0 : System.currentTimeMillis() + dauer);
        if (!r.mitglied(ziel) && neu.mitglied(ziel) && neu.mitglieder().size() > limit) {
            s.sendMessage(Component.text("Mitgliederlimit erreicht."));
            return;
        }
        speichern(s, plot, plot.mitRechten(neu), austritt ? null : von, aktion + " " + ziel, () -> {
            var gast = plugin.getServer().getPlayer(ziel);
            if (gast != null) gast.sendMessage(Component.text("Grundstück " + plot.id() + " · " + rolle(plot.mitRechten(neu), ziel)));
        });
    }

    private void speichern(Player s, Plot plot, Plot neu, UUID verwalter, String aktion, Runnable danach) {
        auftraege.ausfuehren(s, aktion, () -> (verwalter == null || plot.verwaltet(verwalter)) && plots.ersetzen(plot, neu, wettbewerbe::gesperrt), ok -> {
            s.sendMessage(Component.text(ok ? "Änderung gespeichert." : "Unverändert oder nicht mehr verfügbar."));
            if (ok) {
                danach.run();
                for (var gast : plugin.getServer().getOnlinePlayers()) {
                    if (welt.plotBei(gast.getLocation()).filter(plot.id()::equals).isPresent()
                            && !PlotBerechtigungen.darfBetreten(gast, neu, welt.konfiguration()))
                        gast.teleport(welt.wegVor(gast.getWorld(), plot.id()));
                }
            }
        });
    }

    private void flag(Player s, Plot plot, String[] a) {
        var config = welt.konfiguration();
        if (a.length == 1 || a[1].equals("list")) {
            menue.regeln(s, plot);
            return;
        }
        var r = plot.rechte();
        var optionen = r.optionen().mitRegeln(r.regeln());
        var regeln = new TreeMap<>(r.regeln());
        String key = a[1].toLowerCase(Locale.ROOT);
        if (key.equals("chest") && a.length == 3 && !config.gesperrt("containers")) {
            var block = s.getTargetBlockExact(5);
            if (block == null || !(block.getState() instanceof org.bukkit.block.Container)
                    || !welt.plotBei(block.getLocation()).filter(plot.id()::equals).isPresent()
                    || !Set.of("on", "off").contains(a[2])) throw new IllegalArgumentException();
            optionen = optionen.mitKiste(block.getX() + "," + block.getY() + "," + block.getZ(), a[2].equals("on"));
        } else if (key.equals("reset") || key.equals("preset")) {
            boolean confirm = a[a.length - 1].equals("confirm");
            int laenge = a.length - (confirm ? 1 : 0);
            if (laenge != (key.equals("reset") ? 2 : 3)) throw new IllegalArgumentException();
            var profil = key.equals("reset") ? Map.<String, Boolean>of() : config.profile().get(a.length > 2 ? a[2] : "");
            if (profil == null) throw new IllegalArgumentException();
            if (key.equals("reset")) regeln.keySet().removeIf(k -> !config.gesperrt(k));
            profil.forEach((k, v) -> { if (!config.gesperrt(k)) regeln.put(k, v); });
            String befehl = String.join(" ", Arrays.copyOf(a, laenge));
            if (!confirm) {
                vorschauen.put(s.getUniqueId(), new Regelvorschau(plot, befehl, Map.copyOf(regeln), System.currentTimeMillis() + 60000));
                String cmd = "/sp in " + config.weltname() + " " + befehl + " confirm";
                s.sendMessage(Component.text("Neue Regeln " + regeln + " [Übernehmen] " + cmd).clickEvent(ClickEvent.runCommand(cmd)));
                return;
            }
            var v = vorschauen.remove(s.getUniqueId());
            if (v == null || !v.befehl.equals(befehl) || !v.plot.equals(plot) || !v.regeln.equals(regeln)
                    || v.ende < System.currentTimeMillis()) {
                s.sendMessage(Component.text("Die Regelvorschau ist nicht mehr gültig."));
                return;
            }
        } else if (a.length == 3 && PlotOptionen.REGELN.contains(key) && !config.gesperrt(key)) {
            switch (a[2]) {
                case "default" -> regeln.remove(key);
                case "on" -> regeln.put(key, true);
                case "off" -> regeln.put(key, false);
                default -> throw new IllegalArgumentException();
            }
        } else throw new IllegalArgumentException();
        speichern(s, plot, plot.mitRechten(r.mitOptionen(optionen.mitRegeln(regeln))), s.getUniqueId(), String.join(" ", a), () -> { });
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void chat(AsyncChatEvent event) {
        var kanal = kanaele.get(event.getPlayer().getUniqueId());
        if (kanal == null) return;
        event.setCancelled(true);
        var spieler = event.getPlayer();
        var text = event.message();
        plugin.getServer().getScheduler().runTask(plugin, () -> {
            if (spieler.isOnline() && kanal.equals(kanaele.get(spieler.getUniqueId()))) senden(spieler, kanal, text);
        });
    }

    private void senden(Player s, Kanal kanal, Component text) {
        Plot plot = plots.finden(kanal.id).orElse(null);
        if (plot == null || !plot.besitzer().equals(kanal.besitzer) || plot.zensiert()
                || !welt.konfiguration().aktiv("general.team.chat") || !s.hasPermission("simpleplots.use")
                || !empfaengt(s, plot, kanal.team)) {
            kanaele.remove(s.getUniqueId());
            s.sendMessage(Component.text("Plot-Chat beendet. Nachricht nicht versendet."));
            return;
        }
        var nachricht = Component.text((kanal.team ? "[Team " : "[Plot ") + plot.id() + "] " + s.getName() + " » ").append(text);
        for (var gast : s.getWorld().getPlayers()) if (gast.canSee(s) && empfaengt(gast, plot, kanal.team)) gast.sendMessage(nachricht);
    }

    private boolean empfaengt(Player s, Plot plot, boolean team) {
        return welt.plotBei(s.getLocation()).filter(plot.id()::equals).isPresent() && PlotBerechtigungen.darfBetreten(s, plot, welt.konfiguration())
                && (!team || plot.besitzer().equals(s.getUniqueId()) || plot.rechte().mitglied(s.getUniqueId()));
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void wechseln(org.bukkit.event.player.PlayerMoveEvent event) {
        var kanal = kanaele.get(event.getPlayer().getUniqueId());
        if (kanal != null && event.getTo() != null && !welt.plotBei(event.getTo()).filter(kanal.id::equals).isPresent()) {
            kanaele.remove(event.getPlayer().getUniqueId());
            event.getPlayer().sendMessage(Component.text("Plot-Chat beendet."));
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void teleport(org.bukkit.event.player.PlayerTeleportEvent event) { wechseln(event); }

    @EventHandler public void verlassen(PlayerQuitEvent event) {
        UUID id = event.getPlayer().getUniqueId();
        kanaele.remove(id);
        vorschauen.remove(id);
        einladungen.remove(id);
    }
}
