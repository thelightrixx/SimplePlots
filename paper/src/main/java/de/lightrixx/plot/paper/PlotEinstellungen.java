package de.lightrixx.plot.paper;

import org.bukkit.NamespacedKey;
import org.bukkit.entity.Player;
import org.bukkit.persistence.PersistentDataType;

import java.util.List;

public final class PlotEinstellungen {
    public static final List<String> SCHALTER = List.of("anzeige", "besucher", "einladungen", "likes", "grenzen", "sortierung");
    private PlotEinstellungen() { }

    public static String wert(Player spieler, String key) {
        var daten = spieler.getPersistentDataContainer();
        String wert = daten == null ? null : daten.get(new NamespacedKey("simpleplots", key), PersistentDataType.STRING);
        return wert != null ? wert : switch (key) {
                    case "anzeige" -> "standard";
                    case "sortierung" -> "neu";
                    case "besucher", "grenzen" -> "aus";
                    default -> "an";
                };
    }

    public static void wechseln(Player spieler, String key) {
        if (!SCHALTER.contains(key)) return;
        var werte = switch (key) {
            case "anzeige" -> List.of("standard", "actionbar", "title", "aus");
            case "sortierung" -> List.of("neu", "beliebt");
            default -> List.of("an", "aus");
        };
        spieler.getPersistentDataContainer().set(new NamespacedKey("simpleplots", key), PersistentDataType.STRING,
                werte.get((werte.indexOf(wert(spieler, key)) + 1) % werte.size()));
    }
}
