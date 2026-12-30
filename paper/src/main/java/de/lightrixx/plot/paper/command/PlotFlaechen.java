package de.lightrixx.plot.paper.command;

import de.lightrixx.plot.economy.PlotKauf;
import de.lightrixx.plot.model.*;
import de.lightrixx.plot.paper.PlotBerechtigungen;
import de.lightrixx.plot.paper.world.PlotGrenzen;
import de.lightrixx.plot.paper.world.PlotWelt;
import de.lightrixx.plot.service.PlotDienst;
import de.lightrixx.plot.service.WettbewerbDienst;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Player;

import java.io.IOException;
import java.math.BigDecimal;
import java.util.*;

final class PlotFlaechen {
    private final PlotDienst plots;
    private final PlotWelt welt;
    private final PlotAuftraege auftraege;
    private final WettbewerbDienst wettbewerbe;
    private final PlotGrenzen grenzen;
    private final Map<UUID, Vorschau> offen = new HashMap<>();

    private record Vorschau(String befehl, Plot ziel, List<Plot> teile, BigDecimal preis, long ende) { }

    PlotFlaechen(PlotDienst plots, PlotWelt welt, PlotAuftraege auftraege, WettbewerbDienst wettbewerbe, PlotGrenzen grenzen) {
        this.plots = plots;
        this.welt = welt;
        this.auftraege = auftraege;
        this.wettbewerbe = wettbewerbe;
        this.grenzen = grenzen;
    }

    private BigDecimal preis(int anzahl) {
        var config = welt.konfiguration();
        return config.aktiv("general.wirtschaft.aktiv")
                ? config.betrag("general.wirtschaft.preis").multiply(BigDecimal.valueOf(anzahl)) : BigDecimal.ZERO;
    }

    void befehl(Player spieler, String[] args) throws IOException {
        boolean merge = args[0].equals("merge");
        if (!spieler.hasPermission(merge ? "simpleplots.manage" : "simpleplots.claim")
                || !PlotBerechtigungen.modusErlaubt(spieler, spieler.getGameMode())
                || merge && !welt.konfiguration().aktiv("general.funktionen.zusammenlegen")) {
            spieler.sendMessage(Component.text("Diese Flächenaktion ist nicht erlaubt."));
            return;
        }
        try {
            var id = spieler.getUniqueId();
            var config = welt.konfiguration();
            boolean auto = args[0].equals("auto");
            var ort = spieler.getLocation();
            if (!auto && !welt.istPlotWelt(ort.getWorld())) throw new IllegalArgumentException();
            World zielwelt = welt.ladenOderErstellen();
            int limit = PlotBerechtigungen.limit(spieler, "", config.claimLimit());
            int mergeLimit = PlotBerechtigungen.limit(spieler, "merge.", config.zahl("general.team.merge-limit"));
            boolean confirm = args[args.length - 1].equalsIgnoreCase("confirm");
            int laenge = args.length - (confirm ? 1 : 0);
            if (laenge != 2) throw new IllegalArgumentException();
            String befehl = args[0] + " " + args[1];
            offen.values().removeIf(v -> v.ende < System.currentTimeMillis());
            if (confirm) {
                var v = offen.remove(id);
                if (v == null || !v.befehl.equals(befehl)
                        || !merge && !auto && !welt.raster().plotBei(ort.getBlockX(), ort.getBlockZ()).filter(v.ziel.id()::equals).isPresent()
                        || !merge && v.ziel.zellen().size() > config.zahl("general.team.paket-limit")
                        || merge && !welt.plotBei(ort).filter(v.ziel.id()::equals).isPresent()
                        || !merge && preis(v.ziel.zellen().size()).compareTo(v.preis) != 0
                        || v.ziel.zellen().size() > mergeLimit || !innerhalb(v.ziel, zielwelt)) {
                    spieler.sendMessage(Component.text("Die Vorschau ist nicht mehr gültig. Bitte erneut prüfen."));
                    return;
                }
                var kaeufer = new PlotKauf.Kaeufer(id, spieler.getName());
                auftraege.ausfuehren(spieler, befehl, () -> {
                    if (merge) return plots.verbinden(v.teile, id, mergeLimit, wettbewerbe::gesperrt)
                            ? PlotDienst.ClaimErgebnis.CLAIMED : PlotDienst.ClaimErgebnis.BELEGT;
                    if (preis(v.ziel.zellen().size()).compareTo(v.preis) != 0) return PlotDienst.ClaimErgebnis.BELEGT;
                    return plots.paket(v.ziel.id(), kaeufer, limit, v.ziel.zellen());
                }, ergebnis -> {
                    if (ergebnis == PlotDienst.ClaimErgebnis.CLAIMED) {
                        welt.wegrandAktualisieren(zielwelt, v.ziel);
                        if (merge) for (var gast : zielwelt.getPlayers()) {
                            if (welt.plotBei(gast.getLocation()).filter(v.ziel.id()::equals).isPresent()
                                    && !PlotBerechtigungen.darfBetreten(gast, v.ziel, config))
                                gast.teleport(welt.wegVor(zielwelt, v.ziel.id()));
                        }
                        if (auto && spieler.isOnline() && PlotBerechtigungen.modusErlaubt(spieler, spieler.getGameMode()))
                            spieler.teleport(welt.wegVor(zielwelt, v.ziel.id()));
                    }
                    spieler.sendMessage(Component.text(switch (ergebnis) {
                        case CLAIMED -> "Grundstück " + v.ziel.id() + " gespeichert.";
                        case LIMIT -> "Dein Claim-Limit reicht nicht aus.";
                        case KEIN_GELD -> "Dein Guthaben reicht nicht aus.";
                        case WIRTSCHAFT_FEHLT -> "Das Geldsystem ist nicht verfügbar.";
                        case BELEGT -> "Die Fläche hat sich geändert oder ist gesperrt.";
                    }));
                });
                return;
            }
            if (merge) {
                Plot start = welt.plotBei(ort).flatMap(plots::finden).orElseThrow(IllegalArgumentException::new);
                var teile = nachbarn(start, args[1].toLowerCase(Locale.ROOT), id);
                if (teile.size() > 2 && !args[1].equalsIgnoreCase("all")) {
                    for (var teil : teile.subList(1, teile.size())) spieler.sendMessage(Component.text("Nachbar " + teil.id())
                            .clickEvent(ClickEvent.runCommand("/sp merge " + teil.id())));
                    return;
                }
                if (teile.size() < 2 || teile.stream().mapToLong(t -> t.zellen().size()).sum() > mergeLimit)
                    throw new IllegalArgumentException();
                var ziel = teile.stream().reduce(Plot::vereinigtMit).orElseThrow();
                vorschau(spieler, zielwelt, befehl, ziel, teile, limit);
            } else {
                String[] mass = args[1].toLowerCase(Locale.ROOT).split("x", -1);
                boolean karte = auto && args[1].contains(";");
                if (!karte && mass.length != 2) throw new IllegalArgumentException();
                int x = karte ? 1 : Integer.parseInt(mass[0]), z = karte ? 1 : Integer.parseInt(mass[1]);
                if (x < 1 || z < 1 || (long) x * z > Math.min(mergeLimit, config.zahl("general.team.paket-limit"))
                        || plots.belegt(id) + (long) x * z > limit) throw new IllegalArgumentException();
                PlotId start = karte ? PlotId.lesen(args[1]) : auto ? null
                        : welt.raster().plotBei(ort.getBlockX(), ort.getBlockZ()).orElseThrow(IllegalArgumentException::new);
                auftraege.ausfuehren(spieler, "Flächensuche", () -> suchen(start, x, z, id), ziel -> {
                    if (spieler.isOnline()) vorschau(spieler, zielwelt, befehl, ziel, List.of(), limit);
                });
            }
        } catch (IllegalArgumentException | ArithmeticException fehler) {
            spieler.sendMessage(Component.text("Prüfe Fläche, Nachbarn und Limit. Beispiele /sp auto 2x2 oder /sp merge north"));
        }
    }

    private List<Plot> nachbarn(Plot start, String richtung, UUID id) {
        if (!start.besitzer().equals(id) || start.zensiert() || wettbewerbe.gesperrt(start.id()))
            throw new IllegalArgumentException();
        var teile = new LinkedHashSet<Plot>();
        teile.add(start);
        for (var zelle : start.zellen()) {
            List<PlotId> ziele = switch (richtung) {
                case "all" -> zelle.nachbarn();
                case "north" -> List.of(zelle.verschoben(0, -1));
                case "south" -> List.of(zelle.verschoben(0, 1));
                case "east" -> List.of(zelle.verschoben(1, 0));
                case "west" -> List.of(zelle.verschoben(-1, 0));
                default -> {
                    PlotId ziel = PlotId.lesen(richtung);
                    yield zelle.nachbarn().stream().filter(n -> plots.finden(n).equals(plots.finden(ziel))).toList();
                }
            };
            for (var ziel : ziele) plots.finden(ziel).filter(t -> t.besitzer().equals(id) && !t.zensiert()
                    && !wettbewerbe.gesperrt(t.id())).ifPresent(teile::add);
        }
        return List.copyOf(teile);
    }

    private Plot suchen(PlotId start, int breite, int tiefe, UUID id) {
        // Nicht überlappende Rechtecke begrenzen die Suche auf höchstens belegte Zellen + 1 Versuche.
        for (int ring = 0; ; ring++) {
            for (int i = -ring; i <= ring; i++) {
                for (var punkt : List.of(new PlotId(i, ring), new PlotId(i, -ring), new PlotId(ring, i), new PlotId(-ring, i))) {
                    var ecke = start == null ? new PlotId(punkt.x() * breite, punkt.z() * tiefe) : start;
                    var zellen = new HashSet<PlotId>();
                    for (int x = 0; x < breite; x++) for (int z = 0; z < tiefe; z++) zellen.add(ecke.verschoben(x, z));
                    if (zellen.stream().allMatch(plots::frei))
                        return new Plot(ecke, id, Plot.neu(ecke, id).rechte(), PlotProfil.leer(), zellen);
                    if (start != null) return null;
                }
            }
        }
    }

    private boolean innerhalb(Plot ziel, World world) {
        var raster = welt.raster();
        for (var zelle : ziel.zellen()) {
            long x = (long) zelle.x() * raster.rasterweite(), z = (long) zelle.z() * raster.rasterweite();
            if (!world.getWorldBorder().isInside(new Location(world, x, 64, z))
                    || !world.getWorldBorder().isInside(new Location(world, x + raster.groesse() - 1, 64, z + raster.groesse() - 1)))
                return false;
        }
        return true;
    }

    private void vorschau(Player spieler, World world, String befehl, Plot ziel, List<Plot> teile, int limit) {
        if (ziel == null || !innerhalb(ziel, world)) {
            spieler.sendMessage(Component.text("Diese Fläche ist nicht verfügbar."));
            return;
        }
        boolean merge = !teile.isEmpty();
        int anzahl = ziel.zellen().size();
        BigDecimal kosten = merge ? BigDecimal.ZERO : preis(anzahl);
        var x = ziel.zellen().stream().mapToInt(PlotId::x).summaryStatistics();
        var z = ziel.zellen().stream().mapToInt(PlotId::z).summaryStatistics();
        var raster = welt.raster();
        int breite = (x.getMax() - x.getMin()) * raster.rasterweite() + raster.groesse();
        int tiefe = (z.getMax() - z.getMin()) * raster.rasterweite() + raster.groesse();
        var vorher = new HashSet<UUID>();
        teile.forEach(t -> vorher.addAll(t.rechte().mitglieder()));
        vorher.removeAll(ziel.rechte().mitglieder());
        var v = new Vorschau(befehl, ziel, teile, kosten, System.currentTimeMillis() + 60000);
        offen.put(spieler.getUniqueId(), v);
        spieler.sendMessage(Component.text("Hauptplot " + ziel.id() + " " + ziel.profil().name() + " · " + breite + " × " + tiefe
                + " · " + anzahl + " Zellen " + ziel.zellen() + " · Preis " + kosten.toPlainString()
                + " · Restlimit " + (limit - plots.belegt(spieler.getUniqueId()) - (merge ? 0 : anzahl))
                + (merge ? "\nEntfallende Mitglieder " + vorher.size() + " · Sperren " + ziel.rechte().gebannt().size()
                + " · Gemeinsame Regeln " + ziel.rechte().regeln() + " · Einzelkisten werden geschlossen." : "")));
        if (spieler.getWorld().equals(world)) grenzen.vorschau(spieler, ziel, plots, welt.konfiguration());
        spieler.sendMessage(Component.text("[Bestätigen] /sp " + befehl + " confirm")
                .clickEvent(ClickEvent.runCommand("/sp in " + welt.konfiguration().weltname() + " " + befehl + " confirm")));
    }
}
