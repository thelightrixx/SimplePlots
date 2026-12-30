package de.lightrixx.plot.service;

import de.lightrixx.plot.economy.PlotKauf;
import de.lightrixx.plot.model.*;
import de.lightrixx.plot.storage.PlotSpeicher;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

class PlotAusbauTest {
    private final UUID besitzer = UUID.randomUUID(), ziel = UUID.randomUUID();
    private final PlotId id = new PlotId(0, 0);
    private final Plot plot = Plot.neu(id, besitzer);
    private final Plot nachbar = Plot.neu(id.verschoben(1, 0), besitzer);
    private final long zeit = System.currentTimeMillis() + 900000;

    @Test void mergeErweitertKeineFreigabenUndVerkuerztKeineBanns() {
        var links = plot.rechte().mitRolle(ziel, Plot.RollenAktion.TRUST, zeit);
        var rechts = nachbar.rechte().mitRolle(ziel, Plot.RollenAktion.TRUST, zeit + 10);
        var gemeinsam = links.vereinigtMit(rechts);
        assertTrue(gemeinsam.aktiv(zeit - 1).trusted().contains(ziel));
        assertFalse(gemeinsam.aktiv(zeit).trusted().contains(ziel));
        var bann = links.mitRolle(ziel, Plot.RollenAktion.DENY, zeit)
                .vereinigtMit(rechts.mitRolle(ziel, Plot.RollenAktion.DENY, zeit + 10));
        assertTrue(bann.aktiv(zeit).gebannt().contains(ziel));
        assertFalse(bann.aktiv(zeit + 10).gebannt().contains(ziel));
        assertTrue(bann.vereinigtMit(links.mitRolle(ziel, Plot.RollenAktion.DENY, 0)).aktiv(Long.MAX_VALUE).gebannt().contains(ziel));
        assertFalse(links.vereinigtMit(nachbar.rechte()).mitglied(ziel));
    }

    @Test void austrittEntferntKeineSperrenUndAblaufKeineAnderenRollen() {
        var r = plot.rechte().mitRolle(ziel, Plot.RollenAktion.STORAGE, zeit)
                .mitRolle(ziel, Plot.RollenAktion.MANAGER, 0);
        assertTrue(r.aktiv(zeit).verwalter().contains(ziel));
        assertTrue(r.aktiv(zeit).lager().isEmpty());
        assertFalse(r.mitRolle(ziel, Plot.RollenAktion.LEAVE, 0).mitglied(ziel));
        var gebannt = r.mitRolle(ziel, Plot.RollenAktion.DENY, zeit);
        assertTrue(gebannt.mitRolle(ziel, Plot.RollenAktion.LEAVE, 0).gebannt().contains(ziel));
        assertFalse(gebannt.aktiv(zeit).mitglied(ziel));
    }

    @Test void paketPrueftJedeZelleUndSchreibtNurEinenGesamtstand() throws Exception {
        var speicher = new TestSpeicher();
        var dienst = new PlotDienst(speicher, PlotKauf.kostenlos());
        var kauf = new PlotKauf.Kaeufer(besitzer, "Test");
        var zellen = Set.of(id, nachbar.id());
        assertEquals(PlotDienst.ClaimErgebnis.LIMIT, dienst.paket(id, kauf, 1, zellen));
        assertEquals(0, speicher.schritte);
        speicher.fehler = true;
        assertThrows(IOException.class, () -> dienst.paket(id, kauf, 2, zellen));
        assertEquals(0, dienst.anzahlZellen());
        speicher.fehler = false;
        assertEquals(PlotDienst.ClaimErgebnis.CLAIMED, dienst.paket(id, kauf, 2, zellen));
        assertEquals(1, speicher.schritte);
        assertEquals(2, dienst.belegt(besitzer));
        assertEquals(dienst.finden(id), dienst.finden(nachbar.id()));
        assertEquals(PlotDienst.ClaimErgebnis.BELEGT, dienst.paket(id, kauf, 8, zellen));
    }

    @Test void veralteteVorschauKannKeineGeaendertenNachbarnVerschmelzen() throws IOException {
        var dienst = new PlotDienst(new TestSpeicher(), PlotKauf.kostenlos());
        dienst.claim(id, besitzer, 3);
        dienst.claim(nachbar.id(), besitzer, 3);
        var teile = dienst.alle();
        assertFalse(dienst.verbinden(teile, besitzer, 1, p -> false));
        assertFalse(dienst.verbinden(teile, besitzer, 2, nachbar.id()::equals));
        dienst.rolleAendern(nachbar.id(), besitzer, ziel, Plot.RollenAktion.TRUST);
        assertFalse(dienst.verbinden(teile, besitzer, 2, p -> false));
        assertTrue(dienst.verbinden(dienst.alle(), besitzer, 2, p -> false));
        assertEquals(1, dienst.anzahlPlots());
        assertFalse(dienst.finden(id).orElseThrow().darfBauen(ziel));
    }

    private static final class TestSpeicher implements PlotSpeicher {
        private int schritte;
        private boolean fehler;
        public List<Plot> laden() { return List.of(); }
        public void speichern(List<Plot> plots) throws IOException {
            if (fehler) throw new IOException("Schreibfehler");
            schritte++;
        }
    }
}
