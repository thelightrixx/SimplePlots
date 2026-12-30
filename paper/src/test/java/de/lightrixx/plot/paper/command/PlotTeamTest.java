package de.lightrixx.plot.paper.command;

import de.lightrixx.plot.model.Plot;
import de.lightrixx.plot.model.PlotId;
import de.lightrixx.plot.paper.PlotBerechtigungen;
import de.lightrixx.plot.paper.config.PlotKonfiguration;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.permissions.PermissionAttachmentInfo;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class PlotTeamTest {
    @Test void fristenSindBegrenztUndEindeutig() {
        assertEquals(7200000, PlotTeam.dauer("2h"));
        assertEquals(86400000, PlotTeam.dauer("1d"));
        assertEquals(1800000, PlotTeam.dauer("30m"));
        for (String text : Set.of("0d", "3650d", "-1m", "15s", "9999999999999999h"))
            assertThrows(IllegalArgumentException.class, () -> PlotTeam.dauer(text));
    }

    @Test void rangrechteGeltenJeBereichUndNurWennErteilt() {
        var s = mock(Player.class);
        when(s.getEffectivePermissions()).thenReturn(Set.of(
                new PermissionAttachmentInfo(s, "simpleplots.limit.10", null, false),
                new PermissionAttachmentInfo(s, "simpleplots.limit.4", null, true),
                new PermissionAttachmentInfo(s, "simpleplots.limit.7", null, true),
                new PermissionAttachmentInfo(s, "simpleplots.members.limit.20", null, true)));
        when(s.hasPermission("simpleplots.limit.unlimited")).thenReturn(true);
        assertEquals(7, PlotBerechtigungen.limit(s, "", 3));
        when(s.isPermissionSet("simpleplots.limit.unlimited")).thenReturn(true);
        assertEquals(Integer.MAX_VALUE, PlotBerechtigungen.limit(s, "", 3));
        assertEquals(20, PlotBerechtigungen.limit(s, "members.", 5));
        assertEquals(3, PlotBerechtigungen.limit(s, "merge.", 3));
    }

    @Test void weltstandardSperrtBestehendeFreigabeUndUngueltigeProfileBleibenInaktiv(@TempDir Path ordner) throws IOException {
        var config = new PlotKonfiguration(ordner.resolve("config.yml"),
                m -> m != Material.AIR && m != Material.SAND && m != Material.WATER);
        var plot = Plot.neu(new PlotId(0, 0), UUID.randomUUID());
        plot = plot.mitRechten(plot.rechte().mitBesucherRecht(de.lightrixx.plot.model.PlotRechte.BesucherRecht.DOORS, true));
        assertTrue(config.regel(plot, "doors"));
        var pfad = ordner.resolve("config/protection.yml");
        String text = Files.readString(pfad).replace("gesperrte-regeln: []", "gesperrte-regeln: [doors]");
        Files.writeString(pfad, text);
        config.uebernehmen(config.vorbereiten());
        assertFalse(config.regel(plot, "doors"));
        Files.writeString(pfad, text + "\n  falsch: ['nicht-erlaubt=true']\n");
        assertThrows(IOException.class, config::vorbereiten);
        assertFalse(config.regel(plot, "doors"));
    }
}
