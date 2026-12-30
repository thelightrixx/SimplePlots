package de.lightrixx.plot.paper.command;

import de.lightrixx.plot.model.Plot;
import de.lightrixx.plot.model.PlotId;
import de.lightrixx.plot.paper.config.PlotKonfiguration;
import de.lightrixx.plot.paper.storage.YamlDatei;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.slf4j.Logger;

import java.io.IOException;
import java.time.Instant;
import java.util.*;

/** Ausschließlich über die gemeinsame, serielle Speicherwarteschlange aufrufen. */
public final class PlotProtokoll {
    private final PlotKonfiguration config;
    private final Logger log;
    private final YamlDatei verlauf;
    private final YamlDatei meldungen;

    public PlotProtokoll(PlotKonfiguration config, Logger log) {
        this.config = config;
        this.log = log;
        verlauf = new YamlDatei(config.datenordner().resolve("verlauf.yml"));
        meldungen = new YamlDatei(config.datenordner().resolve("meldungen.yml"));
    }

    private List<String> lesen(YamlDatei datei) throws IOException {
        var daten = datei.laden();
        var liste = new ArrayList<String>();
        if (daten.isEmpty()) return liste;
        if (!(daten.get().get("eintraege") instanceof List<?> alt)) throw new IOException("Protokollliste fehlt.");
        long grenze = System.currentTimeMillis() - config.zahl("general.verwaltung.aufbewahrung-tage") * 86400000L;
        for (Object wert : alt) {
            if (!(wert instanceof String text)) throw new IOException("Ungültiger Protokolleintrag.");
            String[] teile = text.split(" ", 4);
            try {
                if (teile.length < 4) throw new IllegalArgumentException();
                PlotId.lesen(teile[1]);
                if (Long.parseLong(teile[0]) >= grenze) liste.add(text);
            } catch (IllegalArgumentException ex) { throw new IOException("Ungültiger Protokolleintrag.", ex); }
        }
        return liste;
    }

    private void speichern(YamlDatei datei, List<String> liste) throws IOException {
        int start = Math.max(0, liste.size() - config.zahl("general.verwaltung.verlauf-limit"));
        var daten = new YamlConfiguration();
        daten.set("eintraege", List.copyOf(liste.subList(start, liste.size())));
        datei.speichern(daten);
    }

    public void geaendert(Map<PlotId, Plot> alt, Map<PlotId, Plot> neu) {
        var ids = new HashSet<>(alt.keySet());
        ids.addAll(neu.keySet());
        ids.removeIf(id -> Objects.equals(alt.get(id), neu.get(id)));
        if (ids.isEmpty()) return;
        try {
            var liste = lesen(verlauf);
            for (var id : ids) {
                var plot = neu.get(id);
                liste.add(System.currentTimeMillis() + " " + id + " " + PlotAuftraege.kontext() + " · "
                        + (plot == null ? "aufgelöst" : plot.besitzer() + " · " + plot.zellen().size() + " Zellen"));
            }
            speichern(verlauf, liste);
        } catch (IOException | RuntimeException e) {
            // Der Plot ist bereits gespeichert. Ein Protokollfehler darf keine Kaufpreiserstattung auslösen.
            log.error("Änderung für {} gespeichert, Verlauf konnte nicht aktualisiert werden.", ids, e);
        }
    }

    public void eintrag(PlotId id, String text) throws IOException {
        var liste = lesen(verlauf);
        liste.add(System.currentTimeMillis() + " " + id + " " + text);
        speichern(verlauf, liste);
    }

    void melden(Player spieler, Plot plot, String grund, PlotAuftraege io) {
        if (!config.aktiv("general.verwaltung.meldungen") || grund.isBlank() || grund.length() > 200
                || grund.codePoints().anyMatch(Character::isISOControl)) {
            spieler.sendMessage(Component.text("Meldungen deaktiviert oder ungültiger Grund (1–200 Zeichen)."));
            return;
        }
        var id = spieler.getUniqueId();
        String name = spieler.getName();
        io.ausfuehren(spieler, "Meldung", () -> {
            var liste = lesen(meldungen);
            long jetzt = System.currentTimeMillis();
            if (!liste.isEmpty()) jetzt = Math.max(jetzt, Long.parseLong(liste.getLast().split(" ", 2)[0]) + 1);
            for (String zeile : liste) {
                var teile = zeile.split(" ", 4);
                if (teile[2].equals(id.toString()) && jetzt - Long.parseLong(teile[0]) < 60000) return false;
            }
            liste.add(jetzt + " " + plot.id() + " " + id + " OFFEN " + name + " · Besitzer " + plot.besitzer() + " · " + grund);
            speichern(meldungen, liste);
            return true;
        }, ok -> spieler.sendMessage(Component.text(ok ? "Meldung eingegangen." : "Bitte eine Minute warten.")));
    }

    void anzeigen(CommandSender sender, PlotId plot, String[] args, PlotAuftraege io) {
        String name = sender.getName();
        io.ausfuehren(sender, "Verwaltung", () -> {
            var liste = lesen(plot == null ? meldungen : verlauf);
            if (plot == null && args.length >= 4 && Set.of("take", "close", "comment").contains(args[2])) {
                String kommentar = args.length > 4 ? String.join(" ", Arrays.copyOfRange(args, 4, args.length)) : "";
                if (kommentar.length() > 200) throw new IOException("Kommentar zu lang.");
                for (int i = 0; i < liste.size(); i++) {
                    var zeile = liste.get(i);
                    if (!zeile.startsWith(args[3] + " ")) continue;
                    String[] teile = zeile.split(" ", 5);
                    String status = switch (args[2]) {
                        case "take" -> "BEARBEITUNG";
                        case "close" -> "ERLEDIGT";
                        default -> teile[3];
                    };
                    if (zeile.length() > 2000) throw new IOException("Kommentargrenze erreicht.");
                    liste.set(i, String.join(" ", teile[0], teile[1], teile[2], status, teile[4], "·", name, args[2], kommentar));
                    speichern(meldungen, liste);
                    break;
                }
            }
            int index = plot == null ? 2 : 3;
            int seite = args.length > index && args[index].matches("[1-9][0-9]{0,5}") ? Integer.parseInt(args[index]) : 1;
            return liste.reversed().stream().filter(e -> plot == null || e.split(" ", 3)[1].equals(plot.toString()))
                    .skip((seite - 1L) * 10).limit(10).toList();
        }, liste -> {
            if (liste.isEmpty()) sender.sendMessage(Component.text("Keine Einträge."));
            for (String zeile : liste) {
                var teile = zeile.split(" ", 3);
                var text = Component.text((plot == null ? "#" + teile[0] + " " : "") + Instant.ofEpochMilli(Long.parseLong(teile[0])) + " · " + teile[1] + " · " + teile[2]);
                if (plot == null) {
                    String prefix = "/sp in " + config.weltname() + " admin ";
                    text = text.append(Component.text(" [Besuchen]").clickEvent(ClickEvent.runCommand(prefix + "visit " + teile[1])))
                            .append(Component.text(" [Übernehmen]").clickEvent(ClickEvent.runCommand(prefix + "reports take " + teile[0])))
                            .append(Component.text(" [Kommentar]").clickEvent(ClickEvent.suggestCommand(prefix + "reports comment " + teile[0] + " ")))
                            .append(Component.text(" [Abschließen]").clickEvent(ClickEvent.runCommand(prefix + "reports close " + teile[0])));
                }
                sender.sendMessage(text);
            }
        });
    }
}
