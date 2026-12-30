package de.lightrixx.plot.paper.storage;

import de.lightrixx.plot.model.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.*;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

class PlotArchivTest {
    @TempDir Path ordner;
    private final PlotId id = new PlotId(0, -1);
    private final Plot plot = Plot.neu(id, UUID.randomUUID());
    private final UUID world = UUID.randomUUID();

    private PlotArchiv.Bezug bezug(Plot stand) {
        return new PlotArchiv.Bezug(world, -64, 320, new PlotRaster(32, 7), stand);
    }

    private PlotArchiv.Inhalt beispiel() throws IOException {
        var daten = new PlotArchiv.Inhalt();
        daten.hinzufuegen("block-0", new byte[]{3, 5, 7});
        daten.hinzufuegen("entity-" + UUID.randomUUID(), new byte[]{1, 2});
        return daten;
    }

    @Test void ueberstehtNeustartUndVerweigertFremdeFlaechen() throws IOException {
        var archiv = new PlotArchiv(ordner);
        var nummer = archiv.speichern(bezug(plot), beispiel(), "clear", 1, 100000);
        var neu = new PlotArchiv(ordner);
        assertEquals(List.of(nummer), neu.liste(id));
        assertArrayEquals(new byte[]{3, 5, 7}, neu.lesen(bezug(plot), nummer, 1).teil(0));
        assertEquals(1, neu.lesen(bezug(plot), nummer, 1).entities().size());
        assertThrows(IOException.class, () -> neu.lesen(bezug(plot.mitBesitzer(UUID.randomUUID())), nummer, 1));
        var merge = plot.vereinigtMit(Plot.neu(id.verschoben(1, 0), plot.besitzer()));
        assertThrows(IOException.class, () -> neu.lesen(bezug(merge), nummer, 1));
        var neuvergabe = plot.mitRechten(plot.rechte().mitOptionen(new PlotOptionen(Map.of(), Map.of(), Set.of(), UUID.randomUUID())));
        assertThrows(IOException.class, () -> neu.lesen(bezug(neuvergabe), nummer, 1));
        assertThrows(IOException.class, () -> neu.lesen(bezug(plot), nummer, 2));
        Files.write(ordner.resolve("sicherungen/0;-1/" + nummer + ".zip"), new byte[]{1});
        assertThrows(IOException.class, () -> neu.lesen(bezug(plot), nummer, 1));
    }

    @Test void unvollstaendigeUndZuGrosseStaendeVerdraengenKeinenVorgaenger() throws IOException {
        var archiv = new PlotArchiv(ordner);
        long alt = archiv.speichern(bezug(plot), beispiel(), "create", 1, 100000);
        assertThrows(IOException.class, () -> archiv.speichern(bezug(plot), beispiel(), "release", 2, 100000));
        assertThrows(IOException.class, () -> archiv.speichern(bezug(plot), beispiel(), "clear", 1, 1));
        assertEquals(List.of(alt), archiv.liste(id));
        long neu = archiv.speichern(bezug(plot), beispiel(), "restore", 1, 100000);
        archiv.kuerzen(id, 1);
        assertEquals(List.of(neu), archiv.liste(id));
        assertTrue(archiv.loeschen(id, neu));
        assertFalse(archiv.loeschen(id, neu));
    }

    @Test void journalBewahrtTeamZieleUndFristen() throws IOException {
        var datei = ordner.resolve("plots.yml");
        var speicher = new PlotYamlSpeicher(datei);
        var gast = UUID.randomUUID();
        var rechte = plot.rechte().mitRolle(gast, Plot.RollenAktion.GUEST, System.currentTimeMillis() + 600000)
                .mitRolle(UUID.randomUUID(), Plot.RollenAktion.MANAGER, 0);
        var optionen = new PlotOptionen(Map.of("entry", false, "doors", true),
                Map.of("member", new PlotProfil.Besuchspunkt(1, 65, -12, 45)), Set.of("1,64,-15"), UUID.randomUUID());
        var neu = plot.mitRechten(rechte.mitOptionen(optionen));
        speicher.speichern(List.of(plot));
        speicher.speichern(List.of(neu));
        var gelesen = new PlotYamlSpeicher(datei).laden().getFirst();
        assertEquals(neu, gelesen);
        assertTrue(gelesen.darfBetreten(gast));
        assertFalse(gelesen.darfBetreten(UUID.randomUUID()));
        assertFalse(gelesen.darfBauen(gast));
    }
}
