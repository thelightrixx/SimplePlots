package de.lightrixx.plot.paper.command;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.AdditionalMatchers.aryEq;
import static org.mockito.Mockito.*;

import org.bukkit.command.PluginCommand;
import org.bukkit.command.PluginCommandYamlParser;
import org.bukkit.command.TabExecutor;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.PluginDescriptionFile;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.ArrayList;
import java.util.List;

class PlotAliasTest {
    @ParameterizedTest
    @ValueSource(strings = {"simpleplots", "sp", "plot", "p"})
    void hauptbefehlUndAliaseErreichenAlleUnterbefehleUndTab(String label) throws Exception {
        var plugin = mock(Plugin.class);
        try (var input = getClass().getResourceAsStream("/plugin.yml")) {
            when(plugin.getDescription()).thenReturn(new PluginDescriptionFile(input));
        }
        when(plugin.isEnabled()).thenReturn(true);
        var command = (PluginCommand) PluginCommandYamlParser.parse(plugin).getFirst();
        assertEquals("simpleplots", command.getName());
        assertEquals(List.of("plot", "p", "sp"), command.getAliases());
        var player = mock(Player.class);
        when(player.hasPermission(anyString())).thenReturn(true);
        var backend = mock(TabExecutor.class);
        when(backend.onCommand(any(), any(), anyString(), any())).thenReturn(true);
        var family = FamilienBefehle.verbinden(backend, backend, (sender, key, values) -> {});
        command.setExecutor(family);
        command.setTabCompleter(family);
        for (var entry : BefehlsKatalog.EINTRAEGE) {
            if (entry.name().equals("help")) continue;
            var arguments = new ArrayList<String>();
            arguments.add(entry.name());
            for (int i = 0; i < entry.minimum(); i++) arguments.add("Argument" + i);
            assertTrue(command.execute(player, label, arguments.toArray(String[]::new)));
            var routed = new ArrayList<>(entry.route());
            routed.addAll(arguments.subList(1, arguments.size()));
            verify(backend)
                    .onCommand(
                            eq(player),
                            eq(command),
                            eq(label),
                            aryEq(routed.toArray(String[]::new)));
        }
        assertEquals(
                BefehlsKatalog.EINTRAEGE.stream()
                        .map(FamilienBefehle.Eintrag::name)
                        .sorted()
                        .toList(),
                command.tabComplete(player, label, new String[] {""}));
    }
}
