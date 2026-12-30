package de.lightrixx.plot.paper;

import de.lightrixx.plot.model.Plot;
import org.bukkit.GameMode;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Player;
import org.bukkit.permissions.Permissible;
import org.bukkit.persistence.PersistentDataType;

public final class PlotBerechtigungen {
    public static final String USE = "simpleplots.use";
    public static final String CLAIM = "simpleplots.claim";
    public static final String MANAGE = "simpleplots.manage";
    public static final String ADMIN = "simpleplots.admin";
    public static final String RELOAD = "simpleplots.reload";
    public static final String DIAGNOSE = "simpleplots.diagnostics";
    public static final String FLY = "simpleplots.fly";
    private static final NamespacedKey PLOT_MODUS = new NamespacedKey("simpleplots", "plot-kreativ");
    private static final NamespacedKey BYPASS_AUS = new NamespacedKey("simpleplots", "bypass-aus");

    private PlotBerechtigungen() {
    }

    public static boolean istAdmin(Permissible spieler) {
        return spieler != null && spieler.hasPermission(ADMIN);
    }

    public static boolean darfBetreten(Player spieler, Plot plot) {
        return bypassAktiv(spieler, "entry") || plot.darfBetreten(spieler.getUniqueId());
    }

    public static boolean darfBetreten(Player spieler, Plot plot, de.lightrixx.plot.paper.config.PlotKonfiguration config) {
        java.util.UUID id = spieler.getUniqueId();
        if (plot.zensiert() || bypassAktiv(spieler, "entry") || plot.besitzer().equals(id)) return true;
        var rechte = plot.rechte();
        if (rechte.gebannt().contains(id)) return false;
        if (rechte.mitglied(id)) return true;
        if (config == null || config.werte() == null) return plot.darfBetreten(id);
        return config.regel(plot, "entry");
    }

    public static int limit(Player spieler, String bereich, int standard) {
        String prefix = "simpleplots." + bereich + "limit.";
        if (spieler.isPermissionSet(prefix + "unlimited") && spieler.hasPermission(prefix + "unlimited")) return Integer.MAX_VALUE;
        int maximum = 0;
        for (var recht : spieler.getEffectivePermissions()) {
            String name = recht.getPermission();
            if (!recht.getValue() || !name.startsWith(prefix)) continue;
            String zahl = name.substring(prefix.length());
            if (zahl.matches("[1-9][0-9]{0,8}")) maximum = Math.max(maximum, Integer.parseInt(zahl));
        }
        return maximum == 0 ? standard : maximum;
    }

    public static boolean bypassAktiv(Player spieler, String aktion) {
        return bypassAktiv(spieler) || spieler != null && spieler.hasPermission("simpleplots.admin.bypass." + aktion)
                && !spieler.getPersistentDataContainer().has(BYPASS_AUS);
    }

    public static boolean bypassAktiv(Player spieler) {
        return spieler != null && spieler.hasPermission("simpleplots.admin.bypass")
                && !spieler.getPersistentDataContainer().has(BYPASS_AUS);
    }

    public static void bypassSetzen(Player spieler, boolean wert) {
        if (wert) {
            spieler.getPersistentDataContainer().remove(BYPASS_AUS);
        } else {
            spieler.getPersistentDataContainer().set(BYPASS_AUS, PersistentDataType.BOOLEAN, true);
        }
    }

    public static boolean modusErlaubt(Permissible spieler, GameMode modus) {
        return modus != null && (modus == GameMode.SURVIVAL || istAdmin(spieler));
    }

    public static boolean adminModusSetzen(Player spieler, GameMode modus) {
        GameMode vorher = spieler.getGameMode();
        spieler.setGameMode(modus);
        if (spieler.getGameMode() != modus) {
            return false;
        }
        var daten = spieler.getPersistentDataContainer();
        if (modus == GameMode.SURVIVAL) {
            daten.remove(PLOT_MODUS);
        } else if (vorher != modus) {
            daten.set(PLOT_MODUS, PersistentDataType.BOOLEAN, true);
        }
        return true;
    }

    public static void modusAmOrtPruefen(Player spieler, boolean inPlotwelt) {
        var daten = spieler.getPersistentDataContainer();
        GameMode modus = spieler.getGameMode();
        boolean plotModus = daten.has(PLOT_MODUS, PersistentDataType.BOOLEAN);
        if (inPlotwelt ? !modusErlaubt(spieler, modus) : plotModus && modus != GameMode.SURVIVAL) {
            spieler.setGameMode(GameMode.SURVIVAL);
        }
        if (plotModus && spieler.getGameMode() == GameMode.SURVIVAL) {
            daten.remove(PLOT_MODUS);
        }
    }
}
