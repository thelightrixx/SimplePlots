package de.lightrixx.plot.paper.listener;

import com.destroystokyo.paper.event.player.PlayerPostRespawnEvent;
import de.lightrixx.plot.model.PlotId;
import de.lightrixx.plot.paper.PlotBerechtigungen;
import de.lightrixx.plot.paper.PlotEinstellungen;
import de.lightrixx.plot.paper.config.PlotNachrichten;
import de.lightrixx.plot.paper.world.PlotWelt;
import de.lightrixx.plot.service.PlotDienst;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.title.Title;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerGameModeChangeEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerPortalEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.event.vehicle.VehicleMoveEvent;
import org.bukkit.plugin.Plugin;

import java.time.Duration;
import java.util.Objects;
import java.util.Optional;

import static net.kyori.adventure.text.minimessage.tag.resolver.Placeholder.unparsed;

public final class PlotZutrittListener implements Listener {
    private static final Title.Times TITELZEITEN = Title.Times.times(
            Duration.ofMillis(250), Duration.ofSeconds(2), Duration.ofMillis(500));
    private final Plugin plugin;
    private final PlotWelt welt;
    private final PlotDienst plots;
    private final PlotNachrichten texte;
    private java.util.function.Predicate<org.bukkit.World> anderePlotwelt = welt -> false;

    public void anderePlotwelten(java.util.function.Predicate<org.bukkit.World> pruefung) { anderePlotwelt = java.util.Objects.requireNonNull(pruefung); }

    public PlotZutrittListener(Plugin plugin, PlotWelt welt, PlotDienst plots, PlotNachrichten texte) {
        this.plugin = plugin;
        this.welt = welt;
        this.plots = plots;
        this.texte = texte;
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void bewegen(PlayerMoveEvent event) {
        if (event.getTo() != null && event.hasChangedBlock() && welt.istPlotWelt(event.getTo().getWorld())) {
            zutrittPruefen(event);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void bewegungAnzeigen(PlayerMoveEvent event) {
        if (event.getTo() != null && event.hasChangedBlock()) {
            plotWechselAnzeigen(event.getPlayer(), event.getFrom(), event.getTo());
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void teleportieren(PlayerTeleportEvent event) {
        if (event.getTo() != null && welt.istPlotWelt(event.getTo().getWorld())) {
            if (!PlotBerechtigungen.modusErlaubt(event.getPlayer(), event.getPlayer().getGameMode())) {
                event.setCancelled(true);
                texte.senden(event.getPlayer(), "zugang.survival");
            } else {
                zutrittPruefen(event);
            }
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void teleportAnzeigen(PlayerTeleportEvent event) {
        welt.rueckkehrMerken(event.getPlayer(), event.getFrom(), event.getTo());
        var id = welt.plotBei(event.getTo());
        if (id.isEmpty()) {
            anzeigeLeeren(event.getPlayer(), event.getFrom());
        }
        if (id.isEmpty() || id.equals(welt.plotBei(event.getFrom()))) {
            return;
        }
        Player spieler = event.getPlayer();
        // Nach dem Teleport senden, damit ein Dimensionswechsel die Anzeige nicht verwirft.
        plugin.getServer().getScheduler().runTask(plugin, () -> {
            if (spieler.isOnline() && id.equals(welt.plotBei(spieler.getLocation()))) {
                plotAnzeigen(spieler, id.get());
            }
        });
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void portal(PlayerPortalEvent event) {
        Location ziel = event.getTo();
        if (welt.istPlotWelt(event.getFrom().getWorld()) || (ziel != null && welt.istPlotWelt(ziel.getWorld()))) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void modusWechseln(PlayerGameModeChangeEvent event) {
        if (welt.istPlotWelt(event.getPlayer().getWorld())
                && !PlotBerechtigungen.modusErlaubt(event.getPlayer(), event.getNewGameMode())) {
            event.setCancelled(true);
            texte.senden(event.getPlayer(), "zugang.survival");
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void respawn(PlayerRespawnEvent event) {
        Location ziel = event.getRespawnLocation();
        bannAmOrt(event.getPlayer(), ziel).ifPresent(id -> event.setRespawnLocation(welt.wegVor(ziel.getWorld(), id)));
    }

    @EventHandler
    public void respawnAbgeschlossen(PlayerPostRespawnEvent event) {
        ankunftAnzeigen(event.getPlayer());
    }

    @EventHandler
    public void beitreten(PlayerJoinEvent event) {
        ankunftAnzeigen(event.getPlayer());
    }

    @EventHandler
    public void weltWechseln(PlayerChangedWorldEvent event) {
        ankunft(event.getPlayer());
    }

    @EventHandler
    public void fahren(VehicleMoveEvent event) {
        if (welt.istPlotWelt(event.getTo().getWorld())) {
            for (var passagier : event.getVehicle().getPassengers()) {
                if (passagier instanceof Player spieler) {
                    bannAmOrt(spieler, event.getTo()).ifPresent(id -> aufWegSetzen(spieler, event.getTo(), id));
                }
            }
        }
    }

    private void zutrittPruefen(PlayerMoveEvent event) {
        Player spieler = event.getPlayer();
        Location ziel = event.getTo();
        bannAmOrt(spieler, ziel).ifPresent(id -> {
            if (bannAmOrt(spieler, event.getFrom()).isPresent()) {
                event.setTo(welt.wegVor(ziel.getWorld(), id));
            } else {
                event.setCancelled(true);
            }
            texte.senden(spieler, "zugang.gebannt");
        });
    }

    private void ankunftAnzeigen(Player spieler) {
        ankunft(spieler);
        welt.plotBei(spieler.getLocation()).ifPresent(id -> plotAnzeigen(spieler, id));
    }

    private void ankunft(Player spieler) {
        if (anderePlotwelt.test(spieler.getWorld())) return;
        boolean plotwelt = welt.istPlotWelt(spieler.getWorld());
        PlotBerechtigungen.modusAmOrtPruefen(spieler, plotwelt);
        if (!plotwelt) {
            return;
        }
        Location ort = spieler.getLocation();
        bannAmOrt(spieler, ort).ifPresent(id -> aufWegSetzen(spieler, ort, id));
    }

    private void plotWechselAnzeigen(Player spieler, Location von, Location ziel) {
        var id = welt.plotBei(ziel);
        var vorher = welt.plotBei(von);
        if (!id.equals(vorher)) vorher.flatMap(plots::finden).filter(t -> !t.zensiert()).ifPresent(t ->
                spieler.getPersistentDataContainer().set(new org.bukkit.NamespacedKey("simpleplots", "zuletzt_" + welt.konfiguration().weltname()),
                        org.bukkit.persistence.PersistentDataType.STRING, t.id().toString()));
        if (id.isPresent() && !id.equals(welt.plotBei(von))) {
            plotAnzeigen(spieler, id.get());
        } else if (id.isEmpty()) {
            anzeigeLeeren(spieler, von);
        }
    }

    private void anzeigeLeeren(Player spieler, Location von) {
        if (welt.plotBei(von).isPresent() && ("actionbar".equals(welt.konfiguration().text("general.betreten.anzeige"))
                || PlotEinstellungen.wert(spieler, "anzeige").equals("actionbar"))) {
            spieler.sendActionBar(Component.empty());
        }
    }

    private void plotAnzeigen(Player spieler, PlotId id) {
        var plot = plots.finden(id).orElse(null);
        var plotId = unparsed("id", id.toString());
        if (plot != null && plot.zensiert()) {
            texte.senden(spieler, "zensur.hinweis");
            anzeigen(spieler, "zensur.titel", "zensur.untertitel", TITELZEITEN);
            return;
        }
        var config = welt.konfiguration();
        if (!config.aktiv("general.betreten.titel")) return;
        var zeiten = Title.Times.times(Duration.ofMillis(config.zahl("general.betreten.einblenden-millis")),
                Duration.ofMillis(config.zahl("general.betreten.anzeigen-millis")), Duration.ofMillis(config.zahl("general.betreten.ausblenden-millis")));
        if (plot == null) {
            anzeigen(spieler, "betreten.frei-titel", "betreten.frei-untertitel", zeiten, plotId);
            return;
        }
        if (!PlotBerechtigungen.darfBetreten(spieler, plot, welt.konfiguration())) {
            return;
        }
        var eigentuemer = spieler.getServer().getPlayer(plot.besitzer());
        if (eigentuemer != null && eigentuemer != spieler && eigentuemer.canSee(spieler)
                && PlotEinstellungen.wert(eigentuemer, "besucher").equals("an"))
            eigentuemer.sendMessage(Component.text(spieler.getName() + " besucht " + plot.id()));
        if (spieler.hasPermission("simpleplots.border") && PlotEinstellungen.wert(spieler, "grenzen").equals("an"))
            spieler.performCommand("simpleplots:simpleplots border");
        var profil = plot.profil();
        String besitzer = Objects.requireNonNullElse(spieler.getServer().getOfflinePlayer(plot.besitzer()).getName(),
                plot.besitzer().toString());
        TagResolver[] platzhalter = {
                plotId, unparsed("owner", besitzer), unparsed("name", profil.name()),
                unparsed("description", profil.beschreibung())
        };
        String titel = profil.name().isEmpty() ? "betreten.titel-ohne-name" : "betreten.titel";
        String untertitel = profil.beschreibung().isEmpty() ? "betreten.untertitel-ohne-beschreibung" : "betreten.untertitel";
        anzeigen(spieler, titel, untertitel, zeiten, platzhalter);
    }

    private void anzeigen(Player spieler, String titel, String untertitel, Title.Times zeiten, TagResolver... platzhalter) {
        var oben = texte.komponente(titel, platzhalter);
        var unten = texte.komponente(untertitel, platzhalter);
        String anzeige = titel.startsWith("zensur.") ? "standard" : PlotEinstellungen.wert(spieler, "anzeige");
        if ("aus".equals(anzeige)) return;
        if ("title".equals(anzeige) || "standard".equals(anzeige) && "title".equals(welt.konfiguration().text("general.betreten.anzeige"))) {
            spieler.showTitle(Title.title(oben, unten, zeiten));
        } else {
            spieler.sendActionBar(oben.append(texte.komponente("betreten.trenner")).append(unten));
        }
    }

    private void aufWegSetzen(Player spieler, Location ort, PlotId id) {
        if (spieler.teleport(welt.wegVor(ort.getWorld(), id))) {
            texte.senden(spieler, "zugang.gebannt");
        }
    }

    private Optional<PlotId> bannAmOrt(Player spieler, Location ort) {
        return welt.plotBei(ort).flatMap(plots::finden)
                .filter(plot -> !PlotBerechtigungen.darfBetreten(spieler, plot, welt.konfiguration())).map(plot -> plot.id());
    }
}
