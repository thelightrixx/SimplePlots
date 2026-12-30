package de.lightrixx.plot.paper.storage;

import de.lightrixx.plot.model.Plot;
import de.lightrixx.plot.model.PlotId;
import de.lightrixx.plot.model.PlotRaster;

import java.io.*;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.zip.*;

/** Eine ZIP-Datei pro Stand. Erst das geprüfte, synchronisierte Archiv wird sichtbar. */
public final class PlotArchiv {
    public static final long MAX_BYTES = 64L * 1024 * 1024;
    private final Path ordner;

    public PlotArchiv(Path daten) {
        ordner = daten.resolve("sicherungen");
    }

    public record Bezug(UUID welt, int unten, int oben, PlotRaster raster, Plot plot) {
        String kennung() {
            return "1|" + welt + "|" + unten + "|" + oben + "|" + raster.groesse() + "|" + raster.wegbreite()
                    + "|" + plot.id() + "|" + plot.besitzer() + "|" + plot.rechte().optionen().sicherungsId()
                    + "|" + plot.zellen().stream().map(PlotId::toString).sorted().toList();
        }
    }

    public static final class Inhalt {
        private final Map<String, byte[]> daten = new LinkedHashMap<>();
        private long bytes;

        public void hinzufuegen(String name, byte[] wert) throws IOException {
            if (wert.length == 0 || (bytes += wert.length) > MAX_BYTES || daten.size() >= 50000
                    || daten.putIfAbsent(name, wert) != null) throw new IOException("Sicherung zu groß oder doppelter Abschnitt " + name);
        }

        public byte[] teil(int nummer) { return daten.get("block-" + nummer); }

        public Map<UUID, byte[]> entities() {
            var liste = new LinkedHashMap<UUID, byte[]>();
            daten.forEach((key, wert) -> {
                if (key.startsWith("entity-")) liste.put(UUID.fromString(key.substring(7)), wert);
            });
            return liste;
        }
    }

    public List<Long> liste(PlotId id) throws IOException {
        var pfad = ordner.resolve(id.toString());
        if (Files.notExists(pfad)) return List.of();
        try (var dateien = Files.list(pfad)) {
            return dateien.filter(p -> Files.isRegularFile(p, LinkOption.NOFOLLOW_LINKS))
                    .map(p -> p.getFileName().toString()).filter(n -> n.matches("[0-9]{13}[.]zip"))
                    .map(n -> Long.parseLong(n.substring(0, 13))).sorted(Comparator.reverseOrder()).toList();
        }
    }

    public long groesse() throws IOException {
        if (Files.notExists(ordner)) return 0;
        long bytes = 0;
        try (var dateien = Files.walk(ordner, 2)) {
            for (var p : dateien.filter(f -> Files.isRegularFile(f, LinkOption.NOFOLLOW_LINKS)).toList())
                bytes = Math.addExact(bytes, Files.size(p));
        }
        return bytes;
    }

    private Path datei(PlotId id, long nummer) {
        return ordner.resolve(id.toString()).resolve(nummer + ".zip");
    }

    public boolean loeschen(PlotId id, long nummer) throws IOException {
        return Files.deleteIfExists(datei(id, nummer));
    }

    public void kuerzen(PlotId id, int anzahl) throws IOException {
        for (long nummer : liste(id).stream().skip(anzahl).toList()) loeschen(id, nummer);
    }

    public long speichern(Bezug bezug, Inhalt inhalt, String grund, int teile, long limit) throws IOException {
        Plot plot = bezug.plot();
        long nummer = Math.max(System.currentTimeMillis(), liste(plot.id()).stream().findFirst().orElse(0L) + 1);
        var ziel = datei(plot.id(), nummer);
        Files.createDirectories(ziel.getParent());
        var temp = Files.createTempFile(ziel.getParent(), "sicherung-", ".tmp");
        try {
            inhalt.hinzufuegen("bezug", bezug.kennung().getBytes(StandardCharsets.UTF_8));
            // Profil und Rechte dienen der Nachvollziehbarkeit und werden niemals automatisch eingespielt.
            inhalt.hinzufuegen("profil.txt", (nummer + " " + grund + "\n" + PlotYamlSpeicher.plotsSchreiben(List.of(plot)).saveToString()).getBytes(StandardCharsets.UTF_8));
            try (var ausgabe = new ZipOutputStream(new BufferedOutputStream(Files.newOutputStream(temp)))) {
                for (var teil : inhalt.daten.entrySet()) {
                    ausgabe.putNextEntry(new ZipEntry(teil.getKey()));
                    ausgabe.write(teil.getValue());
                    ausgabe.closeEntry();
                }
            }
            if (groesse() > limit) throw new IOException("Speichergrenze für Sicherungen erreicht.");
            try (var kanal = FileChannel.open(temp, StandardOpenOption.WRITE)) { kanal.force(true); }
            lesen(temp, bezug, teile);
            Files.move(temp, ziel, StandardCopyOption.ATOMIC_MOVE);
            return nummer;
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    public Inhalt lesen(Bezug bezug, long nummer, int teile) throws IOException {
        return lesen(datei(bezug.plot().id(), nummer), bezug, teile);
    }

    private Inhalt lesen(Path pfad, Bezug bezug, int teile) throws IOException {
        var inhalt = new Inhalt();
        try (var zip = new ZipFile(pfad.toFile())) {
            for (var it = zip.entries(); it.hasMoreElements();) {
                var teil = it.nextElement();
                String key = teil.getName();
                if (teil.getSize() <= 0 || teil.getSize() > MAX_BYTES - inhalt.bytes
                        || !(key.equals("bezug") || key.equals("profil.txt") || key.matches("block-[0-9]+")
                        || key.matches("entity-[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}")))
                    throw new IOException("Ungültiger Archivteil " + key);
                try (var stream = zip.getInputStream(teil)) {
                    byte[] daten = stream.readNBytes((int) teil.getSize() + 1);
                    var crc = new CRC32();
                    crc.update(daten);
                    if (daten.length != teil.getSize() || crc.getValue() != teil.getCrc())
                        throw new IOException("Beschädigter Archivteil " + key);
                    inhalt.hinzufuegen(key, daten);
                }
            }
        }
        if (!Arrays.equals(inhalt.daten.get("bezug"), bezug.kennung().getBytes(StandardCharsets.UTF_8))
                || !inhalt.daten.containsKey("profil.txt") || inhalt.daten.size() != teile + inhalt.entities().size() + 2)
            throw new IOException("Sicherung passt nicht zu Welt, Besitzer oder Fläche.");
        for (int i = 0; i < teile; i++) if (inhalt.teil(i) == null) throw new IOException("Fehlender Abschnitt " + i);
        return inhalt;
    }
}
