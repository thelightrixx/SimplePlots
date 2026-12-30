package de.lightrixx.plot.paper.listener;

import de.lightrixx.plot.model.Plot;
import de.lightrixx.plot.model.PlotRechte;
import de.lightrixx.plot.paper.PlotBerechtigungen;
import de.lightrixx.plot.paper.world.PlotGenerator;
import de.lightrixx.plot.paper.world.PlotWelt;
import de.lightrixx.plot.service.PlotDienst;
import de.lightrixx.plot.service.WettbewerbDienst;
import org.bukkit.Location;
import org.bukkit.block.Block;
import org.bukkit.block.DoubleChest;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.inventory.BlockInventoryHolder;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.projectiles.BlockProjectileSource;
import org.bukkit.projectiles.ProjectileSource;

import java.util.Optional;

final class PlotSchutz {
    private final PlotWelt welt;
    private final PlotDienst plots;
    private final WettbewerbDienst wettbewerbe;

    PlotSchutz(PlotWelt welt, PlotDienst plots, WettbewerbDienst wettbewerbe) {
        this.welt = welt;
        this.plots = plots;
        this.wettbewerbe = wettbewerbe;
    }

    boolean inPlotwelt(Location ort) {
        return ort != null && welt.istPlotWelt(ort.getWorld());
    }

    boolean inPlotwelt(Block block) {
        return welt.istPlotWelt(block.getWorld());
    }

    Optional<Plot> beanspruchterPlot(Location ort) {
        return welt.plotBei(ort).flatMap(plots::finden);
    }

    boolean regel(Location ort, String key) {
        return beanspruchterPlot(ort).map(plot -> welt.konfiguration().regel(plot, key)).orElse(false);
    }

    boolean gast(Player spieler, Location ort, String key) {
        return freierPlotFuer(spieler, ort).filter(plot -> welt.konfiguration().regel(plot, key)).isPresent();
    }

    boolean darfBenutzen(Player spieler, Location ort) {
        return darfBenutzen(spieler, ort, "build");
    }

    boolean darfBenutzen(Player spieler, Location ort, String bereich) {
        if (ort == null) {
            return false;
        }
        if (!inPlotwelt(ort)) {
            return true;
        }
        if (welt.gesperrt(ort) || plots.entfernungBei(welt.raster(), ort.getBlockX(), ort.getBlockZ()).isPresent()
                || beanspruchterPlot(ort).filter(Plot::zensiert).isPresent()) {
            return false;
        }
        if (PlotBerechtigungen.bypassAktiv(spieler, bereich)) {
            return !wettbewerbe.hatGesperrtePlots() || welt.plotBei(ort).filter(wettbewerbe::gesperrt).isEmpty();
        }
        return freierPlotFuer(spieler, ort)
                .filter(plot -> plot.darfBauen(spieler.getUniqueId(), besitzerOnline(spieler, plot))).isPresent();
    }

    boolean darfLagerNutzen(Player spieler, Location ort) {
        if (PlotBerechtigungen.bypassAktiv(spieler, "container") && darfBenutzen(spieler, ort, "container")) return true;
        return freierPlotFuer(spieler, ort).filter(plot ->
                plot.darfLagerNutzen(spieler.getUniqueId(), besitzerOnline(spieler, plot))
                || welt.konfiguration().regel(plot, "containers")
                || !welt.konfiguration().gesperrt("containers") && plot.rechte().optionen().kisten()
                    .contains(ort.getBlockX() + "," + ort.getBlockY() + "," + ort.getBlockZ())).isPresent();
    }

    boolean hatBesucherRecht(Player spieler, Block block, PlotRechte.BesucherRecht recht) {
        return freierPlotFuer(spieler, block.getLocation())
                .filter(plot -> welt.konfiguration().regel(plot, recht.name().toLowerCase(java.util.Locale.ROOT))).isPresent();
    }

    private Optional<Plot> freierPlotFuer(Player spieler, Location ort) {
        if (spieler == null || welt.gesperrt(ort) || !PlotBerechtigungen.modusErlaubt(spieler, spieler.getGameMode())) {
            return Optional.empty();
        }
        return beanspruchterPlot(ort).filter(plot -> !plot.zensiert() && !wettbewerbe.gesperrt(plot.id())
                && PlotBerechtigungen.darfBetreten(spieler, plot, welt.konfiguration()));
    }

    private static boolean besitzerOnline(Player spieler, Plot plot) {
        return plot.rechte().bauhelfer().contains(spieler.getUniqueId()) && spieler.getServer().getPlayer(plot.besitzer()) != null;
    }

    boolean darfBlockAendern(Player spieler, Location ort) {
        if (!inPlotwelt(ort)) {
            return true;
        }
        // Öffentliche Wege und unbeanspruchte Flächen behalten ihren festen Boden.
        if (!ueberWeltboden(ort) || (ort.getBlockY() <= PlotGenerator.BODEN_Y && beanspruchterPlot(ort).isEmpty())) {
            return false;
        }
        return darfBenutzen(spieler, ort);
    }

    boolean blockImClaim(Block block) {
        Location ort = block.getLocation();
        return !welt.gesperrt(ort) && ueberWeltboden(ort) && beanspruchterPlot(ort)
                .filter(plot -> !plot.zensiert() && !wettbewerbe.gesperrt(plot.id())).isPresent();
    }

    boolean wettbewerbGesperrt(Block block) {
        return welt.gesperrt(block.getLocation()) || beanspruchterPlot(block.getLocation()).filter(Plot::zensiert).isPresent()
                || (wettbewerbe.hatGesperrtePlots() && welt.plotBei(block.getLocation()).filter(wettbewerbe::gesperrt).isPresent());
    }

    boolean selberClaim(Location quelle, Location ziel) {
        return ueberWeltboden(quelle) && ueberWeltboden(ziel) && !welt.gesperrt(quelle) && !welt.gesperrt(ziel) && beanspruchterPlot(quelle)
                .filter(plot -> !plot.zensiert() && !wettbewerbe.gesperrt(plot.id())
                        && welt.plotBei(ziel).filter(plot.id()::equals).isPresent())
                .isPresent();
    }

    private boolean ueberWeltboden(Location ort) {
        return inPlotwelt(ort) && ort.getBlockY() > ort.getWorld().getMinHeight();
    }

    boolean selberClaim(Block quelle, Block ziel) {
        return quelle != null && selberClaim(quelle.getLocation(), ziel.getLocation());
    }

    boolean inventarImClaim(Location quelle, Inventory inventar) {
        if (inventar.getHolder(false) instanceof DoubleChest kiste) {
            return kistenhaelfteImClaim(quelle, kiste.getLeftSide(false))
                    && kistenhaelfteImClaim(quelle, kiste.getRightSide(false));
        }
        return selberClaim(quelle, inventar.getLocation());
    }

    private boolean kistenhaelfteImClaim(Location quelle, InventoryHolder haelfte) {
        return haelfte instanceof BlockInventoryHolder block && selberClaim(quelle, block.getBlock().getLocation());
    }

    boolean darfProjektilNutzen(ProjectileSource quelle, Location ziel) {
        if (!inPlotwelt(ziel)) {
            return true;
        }
        if (quelle instanceof Player spieler) {
            return darfBenutzen(spieler, ziel);
        }
        return quelle instanceof BlockProjectileSource block && selberClaim(block.getBlock().getLocation(), ziel);
    }

    boolean darfEntityPlatzieren(Player spieler, Entity entity) {
        Location ort = entity.getLocation();
        if (!inPlotwelt(ort)) {
            return true;
        }
        var flaeche = entity.getBoundingBox();
        int maxX = Location.locToBlock(Math.nextDown(flaeche.getMaxX()));
        int maxZ = Location.locToBlock(Math.nextDown(flaeche.getMaxZ()));
        for (int x = flaeche.getMin().getBlockX(); x <= maxX; x++) {
            for (int z = flaeche.getMin().getBlockZ(); z <= maxZ; z++) {
                if (!darfBenutzen(spieler, new Location(ort.getWorld(), x, ort.getY(), z))) {
                    return false;
                }
            }
        }
        return darfBenutzen(spieler, ort);
    }
}
