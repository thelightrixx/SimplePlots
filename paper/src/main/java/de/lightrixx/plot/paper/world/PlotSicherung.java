package de.lightrixx.plot.paper.world;

import de.lightrixx.plot.model.*;
import de.lightrixx.plot.paper.command.PlotAuftraege;
import de.lightrixx.plot.paper.command.PlotProtokoll;
import de.lightrixx.plot.paper.config.PlotKonfiguration;
import de.lightrixx.plot.paper.storage.PlotArchiv;
import de.lightrixx.plot.paper.storage.YamlDatei;
import de.lightrixx.plot.service.PlotDienst;
import de.lightrixx.plot.service.WettbewerbDienst;
import de.lightrixx.plot.storage.SpeicherAuftraege;
import io.papermc.paper.entity.EntitySerializationFlag;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.structure.Mirror;
import org.bukkit.block.structure.StructureRotation;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.event.*;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.util.BlockVector;

import java.io.*;
import java.util.*;
import java.util.function.Consumer;

/** Pro Welt ein begrenzter Auftrag. Vor der ersten Weltänderung sind Sicherung und Auftrag dauerhaft gespeichert. */
public final class PlotSicherung implements Listener {
    private final JavaPlugin plugin;
    private final PlotWelt welt;
    private final PlotKonfiguration config;
    private final PlotDienst plots;
    private final WettbewerbDienst wettbewerbe;
    private final PlotAuftraege io;
    private final PlotArchiv archiv;
    private final PlotProtokoll protokoll;
    private final PlotEntfernen entfernen;
    private final PlotZensur zensur;
    private final YamlDatei journal;
    private final Map<String, Vorschau> offen = new HashMap<>();
    private Auftrag aktiv;
    private boolean unterbrochen;
    private boolean einsetzen;

    private record Vorschau(Plot plot, String befehl, long ende) { }

    public PlotSicherung(JavaPlugin plugin, PlotWelt welt, PlotDienst plots, WettbewerbDienst wettbewerbe,
                         PlotAuftraege io, PlotProtokoll protokoll, PlotEntfernen entfernen, PlotZensur zensur) {
        this.plugin = plugin;
        this.welt = welt;
        this.config = welt.konfiguration();
        this.plots = plots;
        this.wettbewerbe = wettbewerbe;
        this.io = io;
        this.protokoll = protokoll;
        this.entfernen = entfernen;
        this.zensur = zensur;
        archiv = new PlotArchiv(config.datenordner());
        journal = new YamlDatei(config.datenordner().resolve("sicherungsauftrag.yml"));
        welt.arbeitsbereich(this::betroffen);
    }

    private boolean betroffen(Location ort) {
        return aktiv != null && ort != null && welt.plotBei(ort).filter(aktiv.plot.id()::equals).isPresent();
    }

    public boolean laeuft() { return aktiv != null; }

    public String status() {
        return "Zensur " + zensur.laufend() + " · Entfernung " + entfernen.laufend() + " · Sicherung "
                + (aktiv == null ? "inaktiv" : aktiv.art + " " + aktiv.plot.id() + " · " + aktiv.index + "/" + aktiv.anzahl
                + (unterbrochen ? " · unterbrochen, /sp admin backup resume" : ""));
    }

    public long groesse() throws IOException { return archiv.groesse(); }

    public void beenden() {
        if (aktiv != null) aktiv.freigeben();
        aktiv = null;
    }

    public void fortsetzen() throws IOException {
        var daten = journal.laden();
        if (daten.isEmpty() || "fertig".equals(daten.get().getString("phase"))) return;
        var y = daten.get();
        if (!"anwenden".equals(y.getString("phase")) || !Set.of("clear", "release", "restore").contains(y.getString("art", "")))
            throw new IOException("Unbekannter Sicherungsauftrag.");
        PlotId id = PlotId.lesen(y.getString("id", ""));
        var plot = plots.finden(id);
        if (plot.isEmpty() && "release".equals(y.getString("art")) && plots.frei(id)) {
            fertig();
            unterbrochen = false;
            aktiv = null;
            return;
        }
        var stand = plot.orElseThrow(() -> new IOException("Grundstück für Wiederaufnahme fehlt."));
        if (!Objects.equals(y.getString("kennung"), String.valueOf(stand.rechte().optionen().sicherungsId()))
                || stand.zensiert() || wettbewerbe.gesperrt(stand.id())) throw new IOException("Unpassender Sicherungsauftrag.");
        var auftrag = new Auftrag(plugin.getServer().getConsoleSender(), stand, y.getString("art"), y.getLong("quelle"));
        auftrag.vorher = y.getLong("vorher");
        auftrag.dauerhaft = true;
        aktiv = auftrag;
        unterbrochen = false;
        auftrag.io(() -> {
            archiv.lesen(auftrag.bezug, auftrag.vorher, auftrag.anzahl);
            return auftrag.art.equals("restore") ? archiv.lesen(auftrag.bezug, auftrag.quelle, auftrag.anzahl) : null;
        }, inhalt -> {
            auftrag.quellDaten = inhalt;
            auftrag.spaeter(auftrag::laden);
        });
    }

    private void fertig() throws IOException {
        var y = new YamlConfiguration();
        y.set("phase", "fertig");
        journal.speichern(y);
    }

    public void befehl(CommandSender s, String[] a) throws IOException {
        boolean admin = a[0].equals("admin");
        String typ = admin ? a[1] : a[0];
        boolean backup = typ.equals("backup");
        if (admin && !s.hasPermission("simpleplots.admin." + typ) || !admin && !s.hasPermission("simpleplots.manage")) {
            s.sendMessage(Component.text("Keine Berechtigung."));
            return;
        }
        try {
            int index = admin ? 2 : 1;
            String art = backup ? a.length > index ? a[index] : "list" : typ;
            if (admin && backup && art.equals("resume")) {
                if (unterbrochen) {
                    fortsetzen();
                }
                else s.sendMessage(Component.text(status()));
                return;
            }
            if (aktiv != null || entfernen.laufend() > 0 || zensur.laufend() > 0) {
                s.sendMessage(Component.text(status()));
                return;
            }
            int position = backup ? index + 1 : index;
            int argumente = a.length - (a[a.length - 1].equals("confirm") ? 1 : 0);
            if (!admin && (backup ? a.length > 2 : argumente != 1)) throw new IllegalArgumentException();
            if (admin && argumente != position + (Set.of("restore", "delete").contains(art) ? 2 : 1)
                    && !(backup && Set.of("create", "list").contains(art) && argumente <= position))
                throw new IllegalArgumentException();
            String ziel = admin && a.length > position ? a[position] : "~";
            PlotId id = ziel.equals("~") ? s instanceof Player spieler
                    ? welt.plotBei(spieler.getLocation()).orElseThrow(IllegalArgumentException::new) : null : PlotId.lesen(ziel);
            if (id == null) throw new IllegalArgumentException();
            var aktuell = plots.finden(id);
            if (admin && typ.equals("remove") && plots.entfernung(id).isPresent()) {
                entfernen.befehl(s, id, false);
                return;
            }
            Plot plot = aktuell.orElseGet(() -> Plot.neu(id, new UUID(0, 0)));
            if (!admin && (!(s instanceof Player spieler) || !plot.besitzer().equals(spieler.getUniqueId())))
                throw new IllegalArgumentException();
            if (backup && art.equals("list")) {
                io.ausfuehren(s, "Sicherungsliste", () -> archiv.liste(plot.id()), liste -> {
                    s.sendMessage(Component.text("Sicherungen " + plot.id() + " · " + liste.size()));
                    for (var nummer : liste) {
                        var text = Component.text(nummer + " · " + java.time.Instant.ofEpochMilli(nummer));
                        if (admin) text = text.append(Component.text(" [Einspielen]").clickEvent(ClickEvent.runCommand(
                                "/sp in " + config.weltname() + " admin backup restore " + plot.id() + " " + nummer)));
                        s.sendMessage(text);
                    }
                });
                return;
            }
            if (backup && !(admin ? Set.of("create", "restore", "delete") : Set.of("create")).contains(art))
                throw new IllegalArgumentException();
            long quelle = Set.of("restore", "delete").contains(art) && a.length > 4 ? Long.parseLong(a[4]) : 0;
            if (Set.of("restore", "delete").contains(art) && quelle < 1) throw new IllegalArgumentException();
            if (!admin && !config.aktiv("general.sicherung." + switch (art) {
                case "clear" -> "spieler-leeren";
                case "release" -> "spieler-zurueckgeben";
                default -> "spieler-sichern";
            })) {
                s.sendMessage(Component.text("Diese Funktion ist für Besitzer deaktiviert."));
                return;
            }
            if (plot.zensiert() || wettbewerbe.gesperrt(plot.id()) || aktuell.isEmpty() && !Set.of("remove", "delete").contains(art))
                throw new IllegalArgumentException();
            if (!art.equals("create")) {
                boolean bestaetigt = a[a.length - 1].equals("confirm");
                String befehl = String.join(" ", Arrays.copyOf(a, a.length - (bestaetigt ? 1 : 0)));
                offen.values().removeIf(v -> v.ende < System.currentTimeMillis());
                if (!bestaetigt) {
                    offen.put(s.getName(), new Vorschau(plot, befehl, System.currentTimeMillis() + 60000));
                    String cmd = "/sp in " + config.weltname() + " " + befehl + " confirm";
                    s.sendMessage(Component.text("Achtung · " + art + " · " + plot.id() + " · " + plot.zellen().size()
                            + " Zellen. " + (art.equals("delete") ? "Archiv endgültig löschen." :
                            "Aktuellen Inhalt sichern und ersetzen. Inventare und Tiere betroffen.") + " [Bestätigen] " + cmd)
                            .clickEvent(ClickEvent.runCommand(cmd)));
                    return;
                }
                var v = offen.remove(s.getName());
                if (v == null || !v.befehl.equals(befehl) || !v.plot.equals(plot)) throw new IllegalArgumentException();
            }
            if (art.equals("delete")) {
                String name = s.getName();
                io.ausfuehren(s, "Archiv löschen", () -> {
                    if (!archiv.loeschen(plot.id(), quelle)) return false;
                    protokoll.eintrag(plot.id(), name + " · Archiv gelöscht " + quelle);
                    return true;
                }, ok -> s.sendMessage(Component.text(ok ? "Archiv gelöscht." : "Archiv fehlt.")));
                return;
            }
            var auftrag = new Auftrag(s, plot, art, quelle);
            aktiv = auftrag;
            auftrag.start(!admin);
        } catch (IllegalArgumentException | ArithmeticException fehler) {
            s.sendMessage(Component.text("Plot, Stand oder Bestätigung ungültig. Prüfe den Standort und mögliche Sperren."));
        }
    }

    private final class Auftrag {
        private final CommandSender sender;
        private final String name;
        private final World world;
        private final String art;
        private final long quelle;
        private final List<PlotZensur.Flaeche> teile;
        private final List<Long> chunks;
        private final int schichten;
        private final int anzahl;
        private final Plot plot;
        private final PlotArchiv.Bezug bezug;
        private final Plot original;
        private int geladen;
        private int index;
        private long vorher;
        private boolean dauerhaft;
        private boolean details;
        private final BitSet mitBlockdaten = new BitSet();
        private PlotArchiv.Inhalt quellDaten;
        private PlotArchiv.Inhalt daten = new PlotArchiv.Inhalt();

        Auftrag(CommandSender sender, Plot original, String art, long quelle) throws IOException {
            this.sender = sender;
            this.name = sender.getName();
            this.art = art;
            this.quelle = quelle;
            this.original = original;
            var r = original.rechte();
            var opt = r.optionen();
            plot = opt.sicherungsId() == null ? original.mitRechten(r.mitOptionen(new PlotOptionen(r.regeln(),
                    opt.ziele(), opt.kisten(), UUID.randomUUID()))) : original;
            int maximum = config.zahl("protection.zensur-maximale-chunks");
            var raster = welt.raster();
            if ((long) plot.zellen().size() * raster.groesse() * raster.groesse() > maximum * 256L)
                throw new IllegalArgumentException("Zu viele Chunks");
            for (var id : plot.zellen()) {
                if (Math.abs((long) raster.mitteX(id)) + raster.groesse() > 29999984
                        || Math.abs((long) raster.mitteZ(id)) + raster.groesse() > 29999984) throw new IllegalArgumentException();
            }
            teile = PlotZensur.flaechen(plot, raster);
            chunks = teile.stream().map(t -> ((long) (t.x() >> 4) << 32) | ((t.z() >> 4) & 0xffffffffL)).distinct().toList();
            if (chunks.size() > maximum) throw new IllegalArgumentException("Zu viele Chunks");
            world = welt.ladenOderErstellen();
            bezug = new PlotArchiv.Bezug(world.getUID(), world.getMinHeight(), world.getMaxHeight(), raster, plot);
            schichten = (world.getMaxHeight() - world.getMinHeight() + 15) / 16;
            anzahl = Math.multiplyExact(teile.size(), schichten);
            if (anzahl > 48000) throw new IllegalArgumentException("Zu viele Abschnitte");
        }

        void start(boolean spieler) {
            sender.sendMessage(Component.text("Sicherung für " + plot.id() + " wird vorbereitet."));
            io(() -> {
                if (spieler && !art.equals("create") && archiv.liste(plot.id()).stream().anyMatch(n ->
                        System.currentTimeMillis() - n < config.zahl("general.sicherung.wartezeit-minuten") * 60000L))
                    throw new IOException("Wartezeit vor erneutem Zurücksetzen noch aktiv.");
                if (wettbewerbe.gesperrt(plot.id()) || !(leer() ? plots.frei(plot.id()) :
                        plots.finden(plot.id()).filter(original::equals).isPresent())) throw new IOException("Fläche geändert.");
                if (!leer() && original != plot && !plots.ersetzen(original, plot, wettbewerbe::gesperrt))
                    throw new IOException("Sicherungskennung konnte nicht gespeichert werden.");
                return art.equals("restore") ? archiv.lesen(bezug, quelle, anzahl) : null;
            }, inhalt -> {
                quellDaten = inhalt;
                spaeter(this::laden);
            });
        }

        private boolean leer() { return plot.besitzer().equals(new UUID(0, 0)); }

        void laden() throws IOException {
            for (var s : world.getPlayers()) {
                if (betroffen(s.getLocation()) && !s.teleport(welt.wegVor(world, plot.id())))
                    throw new IOException("Spieler kann nicht sicher versetzt werden.");
            }
            if (geladen < chunks.size()) {
                long key = chunks.get(geladen++);
                world.addPluginChunkTicket((int) (key >> 32), (int) key, plugin);
                spaeter(this::laden);
                return;
            }
            if (quellDaten != null) pruefeEntities();
            if (dauerhaft) { anwenden(); return; }
            for (var entity : entities()) {
                if (entity.getVehicle() != null) {
                    if (!betroffen(entity.getVehicle().getLocation())) throw new IOException("Fahrzeug überquert Grenze.");
                    continue;
                }
                if (PlotZensur.baum(entity).stream().anyMatch(e -> e instanceof Player || !betroffen(e.getLocation())))
                    throw new IOException("Passagiere überqueren Grenze.");
                daten.hinzufuegen("entity-" + entity.getUniqueId(), plugin.getServer().getUnsafe().serializeEntity(entity,
                        EntitySerializationFlag.FORCE, EntitySerializationFlag.MISC, EntitySerializationFlag.PASSENGERS));
            }
            spaeter(this::abschnitte);
        }

        private List<Entity> entities() {
            var liste = new ArrayList<Entity>();
            for (long key : chunks) for (Entity entity : world.getChunkAt((int) (key >> 32), (int) key).getEntities())
                if (!(entity instanceof Player) && betroffen(entity.getLocation())) liste.add(entity);
            return liste;
        }

        private void pruefeEntities() throws IOException {
            var ids = new HashSet<UUID>();
            for (var eintrag : quellDaten.entities().entrySet()) {
                var entity = plugin.getServer().getUnsafe().deserializeEntity(eintrag.getValue(), world, true, true);
                if (!eintrag.getKey().equals(entity.getUniqueId())) throw new IOException("Falsche Entity-Kennung.");
                for (var teil : PlotZensur.baum(entity)) {
                    var vorhanden = plugin.getServer().getEntity(teil.getUniqueId());
                    if (teil instanceof Player || !ids.add(teil.getUniqueId()) || !betroffen(teil.getLocation())
                            || vorhanden != null && !betroffen(vorhanden.getLocation()))
                        throw new IOException("Entity nicht eindeutig auf dem Plot: " + teil.getUniqueId());
                }
            }
        }

        private void abschnitte() throws IOException {
            long ende = System.nanoTime() + config.zahl("protection.zensur-zeitbudget-millis") * 1000000L;
            int max = config.zahl("protection.zensur-abschnitte-pro-tick");
            do {
                var teil = teile.get(index / schichten);
                int y = world.getMinHeight() + index % schichten * 16;
                var ort = new Location(world, teil.x(), y, teil.z());
                var mass = new BlockVector(teil.breite(), Math.min(16, world.getMaxHeight() - y), teil.tiefe());
                var manager = plugin.getServer().getStructureManager();
                if (!dauerhaft) {
                    var struktur = manager.createStructure();
                    struktur.fill(ort, mass, false);
                    try (var puffer = new ByteArrayOutputStream()) {
                        manager.saveStructure(puffer, struktur);
                        daten.hinzufuegen("block-" + index, puffer.toByteArray());
                    }
                    if (quellDaten != null) struktur(index, mass);
                } else if (quellDaten == null) {
                    for (int x = teil.x(); x < teil.x() + teil.breite(); x++)
                        for (int z = teil.z(); z < teil.z() + teil.tiefe(); z++)
                            for (int h = y; h < y + mass.getBlockY(); h++) {
                                var block = world.getBlockAt(x, h, z);
                                Material material = entfernen.standardMaterial(world, x, h, z);
                                if (block.getType() == material && !(block.getState(false) instanceof org.bukkit.block.TileState)) continue;
                                if (block.getType() != Material.AIR) block.setType(Material.AIR, false);
                                if (material != Material.AIR) block.setType(material, false);
                            }
                } else {
                    if (details && !mitBlockdaten.get(index)) { index++; continue; }
                    var struktur = struktur(index, mass);
                    if (details) struktur.place(ort, false, StructureRotation.NONE, Mirror.NONE, 0, 1, new Random(0));
                    else for (var block : struktur.getPalettes().getFirst().getBlocks()) {
                        var ziel = world.getBlockAt(teil.x() + block.getX(), y + block.getY(), teil.z() + block.getZ());
                        // Nur Block-Entities benötigen den zweiten Durchgang mit den vollständigen NBT-Daten.
                        if (block instanceof org.bukkit.block.TileState) mitBlockdaten.set(index);
                        if (!ziel.getBlockData().equals(block.getBlockData())) ziel.setBlockData(block.getBlockData(), false);
                    }
                }
                index++;
            } while (index < anzahl && --max > 0 && System.nanoTime() < ende);
            if (index < anzahl) spaeter(this::abschnitte);
            else if (!dauerhaft) sichern();
            else if (quellDaten != null && !details) {
                details = true;
                index = 0;
                spaeter(this::abschnitte);
            } else abschliessen();
        }

        private org.bukkit.structure.Structure struktur(int nr, BlockVector mass) throws IOException {
            try (var in = new ByteArrayInputStream(quellDaten.teil(nr))) {
                var struktur = plugin.getServer().getStructureManager().loadStructure(in);
                if (!mass.equals(struktur.getSize()) || struktur.getPaletteCount() != 1)
                    throw new IOException("Abweichende Abschnittsgröße.");
                return struktur;
            }
        }

        private void sichern() {
            io(() -> {
                vorher = archiv.speichern(bezug, daten, art, anzahl, config.zahl("general.sicherung.speicher-mib") * 1048576L);
                protokoll.eintrag(plot.id(), name + " · Sicherung " + vorher + " vor " + art);
                if (art.equals("create") || art.equals("remove")) {
                    archiv.kuerzen(plot.id(), config.zahl("general.sicherung.staende"));
                    if (art.equals("remove") && !plots.entfernen(plot.id(), leer() ? Optional.empty() : Optional.of(plot), wettbewerbe::gesperrt))
                        throw new IOException("Entfernen nach Sicherung abgelehnt.");
                } else {
                    var y = new YamlConfiguration();
                    y.set("phase", "anwenden");
                    y.set("art", art);
                    y.set("id", plot.id().toString());
                    y.set("kennung", plot.rechte().optionen().sicherungsId().toString());
                    y.set("quelle", quelle);
                    y.set("vorher", vorher);
                    journal.speichern(y);
                    dauerhaft = true;
                }
                return vorher;
            }, nummer -> {
                daten = null;
                if (art.equals("remove")) {
                    try {
                        entfernen.befehl(sender, plot.id(), false);
                        ende();
                    } catch (IOException e) { fehler(e); }
                } else if (art.equals("create")) ende();
                else spaeter(this::anwenden);
            });
        }

        private void anwenden() throws IOException {
            if (quellDaten != null) pruefeEntities();
            for (var entity : entities()) entity.remove();
            index = 0;
            spaeter(this::abschnitte);
        }

        private void abschliessen() throws IOException {
            if (quellDaten != null) {
                einsetzen = true;
                try {
                    for (byte[] bytes : quellDaten.entities().values()) {
                        Entity entity = plugin.getServer().getUnsafe().deserializeEntity(bytes, world, true, true);
                        for (var teil : PlotZensur.baum(entity))
                            if (!teil.isValid() && !teil.spawnAt(teil.getLocation())) throw new IOException("Entity fehlt: " + teil.getType());
                    }
                } finally { einsetzen = false; }
            }
            world.save(true);
            io(() -> {
                if (art.equals("release") && plots.freigeben(plot.id(), wettbewerbe::gesperrt) != PlotDienst.Aenderung.GEAENDERT)
                    throw new IOException("Freigabe fehlgeschlagen.");
                fertig();
                dauerhaft = false;
                protokoll.eintrag(plot.id(), name + " · " + art + " abgeschlossen · " + quelle);
                archiv.kuerzen(plot.id(), config.zahl("general.sicherung.staende"));
                return true;
            }, ok -> {
                welt.wegrandAktualisieren(world, plot);
                ende();
            });
        }

        private void ende() {
            freigeben();
            aktiv = null;
            unterbrochen = false;
            sender.sendMessage(Component.text("Sicherung " + vorher + " gespeichert · " + plot.id()));
        }

        void freigeben() {
            for (int i = 0; i < geladen; i++) {
                long key = chunks.get(i);
                world.removePluginChunkTicket((int) (key >> 32), (int) key, plugin);
            }
            geladen = 0;
        }

        private void fehler(Exception ex) {
            plugin.getSLF4JLogger().error("Plotauftrag {} auf {} unterbrochen.", art, plot.id(), ex);
            freigeben();
            unterbrochen = dauerhaft;
            if (!dauerhaft) aktiv = null;
            sender.sendMessage(Component.text(dauerhaft ? "Auftrag gesperrt. Ursache prüfen und /sp admin backup resume verwenden."
                    : "Auftrag abgebrochen. Keine Weltänderung erfolgt. Serverprotokoll prüfen."));
        }

        private void spaeter(Schritt schritt) {
            if (!plugin.isEnabled() || plugin.getServer().isStopping()) return;
            plugin.getServer().getScheduler().runTask(plugin, () -> {
                if (!plugin.isEnabled() || plugin.getServer().isStopping() || aktiv != this || unterbrochen) return;
                try { schritt.start(); }
                catch (RuntimeException | IOException e) { fehler(e); }
            });
        }

        private <T> void io(SpeicherAuftraege.Auftrag<T> schritt, Consumer<T> danach) {
            boolean[] ok = {false};
            io.ausfuehren(plugin.getServer().getConsoleSender(), "Plotauftrag " + plot.id(), schritt, wert -> {
                danach.accept(wert);
                ok[0] = true;
            }, () -> { if (!ok[0]) fehler(new IOException("Speicherung oder Rückmeldung fehlgeschlagen.")); });
        }
    }

    @FunctionalInterface private interface Schritt { void start() throws IOException; }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void beitreten(org.bukkit.event.player.PlayerJoinEvent e) {
        if (betroffen(e.getPlayer().getLocation())) e.getPlayer().teleport(welt.wegVor(aktiv.world, aktiv.plot.id()));
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void respawn(org.bukkit.event.player.PlayerRespawnEvent e) {
        if (betroffen(e.getRespawnLocation())) e.setRespawnLocation(welt.wegVor(aktiv.world, aktiv.plot.id()));
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void schaden(org.bukkit.event.entity.EntityDamageEvent e) {
        if (betroffen(e.getEntity().getLocation())) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void aufheben(org.bukkit.event.entity.EntityPickupItemEvent e) {
        if (betroffen(e.getItem().getLocation())) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void bewegen(PlayerMoveEvent e) { if (betroffen(e.getTo())) e.setCancelled(true); }
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void teleport(PlayerTeleportEvent e) { bewegen(e); }
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void physik(org.bukkit.event.block.BlockPhysicsEvent e) { if (betroffen(e.getBlock().getLocation())) e.setCancelled(true); }
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void spawn(org.bukkit.event.entity.EntitySpawnEvent e) { if (!einsetzen && betroffen(e.getLocation())) e.setCancelled(true); }
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void bewegen(io.papermc.paper.event.entity.EntityMoveEvent e) {
        if (betroffen(e.getFrom()) || betroffen(e.getTo())) e.setCancelled(true);
    }
}
