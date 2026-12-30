package de.lightrixx.plot.model;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

public record PlotOptionen(Map<String, Boolean> regeln, Map<String, PlotProfil.Besuchspunkt> ziele,
                           Set<String> kisten, UUID sicherungsId) {
    public static final Set<String> REGELN = Set.of("doors", "switches", "containers", "beds", "vehicles",
            "animals", "itemframes", "armorstands", "pvp", "mob-damage", "animal-damage", "mob-spawning",
            "animal-spawning", "fire-spread", "growth", "leaf-decay", "redstone", "item-drop", "item-pickup", "entry");

    public static final PlotOptionen LEER = new PlotOptionen(Map.of(), Map.of(), Set.of(), null);

    public PlotOptionen {
        regeln = Map.copyOf(regeln);
        ziele = Map.copyOf(ziele);
        kisten = Set.copyOf(kisten);
        if (!REGELN.containsAll(regeln.keySet()) || !Set.of("member", "owner").containsAll(ziele.keySet())
                || kisten.size() > 128 || kisten.stream().anyMatch(k -> !k.matches("-?[0-9]+,-?[0-9]+,-?[0-9]+")))
            throw new IllegalArgumentException("Ungültige Plotoptionen.");
    }

    public PlotOptionen mitRegeln(Map<String, Boolean> neu) {
        return new PlotOptionen(neu, ziele, kisten, sicherungsId);
    }

    public PlotOptionen mitZiel(String rolle, PlotProfil.Besuchspunkt punkt) {
        var neu = new HashMap<>(ziele);
        if (punkt == null) neu.remove(rolle);
        else neu.put(rolle, punkt);
        return new PlotOptionen(regeln, neu, kisten, sicherungsId);
    }

    public PlotOptionen mitKiste(String ort, boolean offen) {
        var neu = new HashSet<>(kisten);
        if (offen) neu.add(ort);
        else neu.remove(ort);
        return new PlotOptionen(regeln, ziele, neu, sicherungsId);
    }

    public PlotOptionen getrennt() {
        return new PlotOptionen(regeln, Map.of(), Set.of(), null);
    }

    public PlotOptionen vereinigen(PlotOptionen andere) {
        var neu = new HashMap<String, Boolean>();
        for (String key : REGELN) {
            Boolean a = regeln.get(key), b = andere.regeln.get(key);
            // Nur gemeinsame Freigaben, aber jede ausdrückliche Einschränkung übernehmen.
            if (Boolean.FALSE.equals(a) || Boolean.FALSE.equals(b)) neu.put(key, false);
            else if (a != null && b != null) neu.put(key, true);
        }
        return new PlotOptionen(neu, ziele, Set.of(), null);
    }
}
