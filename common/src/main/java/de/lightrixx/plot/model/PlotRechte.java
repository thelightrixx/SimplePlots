package de.lightrixx.plot.model;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

public record PlotRechte(Set<UUID> trusted, Set<UUID> bauhelfer, Set<UUID> lager, Set<UUID> gebannt,
                         Set<BesucherRecht> besucher, Set<UUID> verwalter, Set<UUID> gaeste,
                         Map<String, Long> fristen, PlotOptionen optionen) {
    public PlotRechte(Set<UUID> trusted, Set<UUID> bauhelfer, Set<UUID> lager, Set<UUID> gebannt, Set<BesucherRecht> besucher) {
        this(trusted, bauhelfer, lager, gebannt, besucher, Set.of(), Set.of(), Map.of(), PlotOptionen.LEER);
    }

    public PlotRechte mitOptionen(PlotOptionen neu) {
        var rechte = new HashSet<BesucherRecht>();
        if (neu.regeln().getOrDefault("doors", false)) rechte.add(BesucherRecht.DOORS);
        if (neu.regeln().getOrDefault("switches", false)) rechte.add(BesucherRecht.SWITCHES);
        return new PlotRechte(trusted, bauhelfer, lager, gebannt, rechte, verwalter, gaeste, fristen, neu);
    }

    public boolean mitglied(UUID id) {
        return verwalter.contains(id) || gaeste.contains(id) || trusted.contains(id) || bauhelfer.contains(id) || lager.contains(id);
    }

    public Set<UUID> mitglieder() {
        var alle = new HashSet<UUID>(trusted);
        alle.addAll(bauhelfer);
        alle.addAll(lager);
        alle.addAll(verwalter);
        alle.addAll(gaeste);
        return Set.copyOf(alle);
    }

    public PlotRechte aktiv(long jetzt) {
        if (fristen.isEmpty()) return this;
        PlotRechte neu = this;
        for (var eintrag : fristen.entrySet()) {
            if (eintrag.getValue() <= jetzt) {
                String[] teile = eintrag.getKey().split(":");
                neu = neu.mitRolle(UUID.fromString(teile[1]), Plot.RollenAktion.valueOf("UN" + teile[0]), 0);
            }
        }
        return neu;
    }

    public Map<String, Boolean> regeln() {
        if (besucher.isEmpty()) return optionen.regeln();
        var werte = new HashMap<>(optionen.regeln());
        for (var recht : besucher) werte.put(recht.name().toLowerCase(java.util.Locale.ROOT), true);
        return Map.copyOf(werte);
    }

    public PlotRechte {
        verwalter = Set.copyOf(verwalter);
        gaeste = Set.copyOf(gaeste);
        fristen = Map.copyOf(fristen);
        java.util.Objects.requireNonNull(optionen);
        for (var eintrag : fristen.entrySet()) {
            var teile = eintrag.getKey().split(":", -1);
            if (teile.length != 2 || eintrag.getValue() <= 0 || !(switch (teile[0]) {
                case "TRUST" -> trusted;
                case "ADD" -> bauhelfer;
                case "STORE" -> lager;
                case "DENY" -> gebannt;
                case "MANAGER" -> verwalter;
                case "GUEST" -> gaeste;
                default -> throw new IllegalArgumentException("Unbekannte Rollenfrist.");
            }).contains(UUID.fromString(teile[1]))) throw new IllegalArgumentException("Ungültige Rollenfrist.");
        }
        trusted = Set.copyOf(trusted);
        bauhelfer = Set.copyOf(bauhelfer);
        lager = Set.copyOf(lager);
        gebannt = Set.copyOf(gebannt);
        besucher = Set.copyOf(besucher);
        for (UUID spieler : gebannt) {
            if (verwalter.contains(spieler) || gaeste.contains(spieler) || trusted.contains(spieler) || bauhelfer.contains(spieler) || lager.contains(spieler)) {
                throw new IllegalArgumentException("Gebannte Spieler dürfen keine Plot-Rechte haben.");
            }
        }
        if (bauhelfer.stream().anyMatch(trusted::contains)) {
            throw new IllegalArgumentException("Trusted und Bauhelfer dürfen sich nicht überschneiden.");
        }
    }

    boolean enthaelt(UUID spieler) {
        return verwalter.contains(spieler) || gaeste.contains(spieler) || trusted.contains(spieler) || bauhelfer.contains(spieler) || lager.contains(spieler) || gebannt.contains(spieler);
    }

    PlotRechte mitRolle(UUID spieler, Plot.RollenAktion aktion) {
        return mitRolle(spieler, aktion, 0);
    }

    public PlotRechte mitRolle(UUID spieler, Plot.RollenAktion aktion, long bis) {
        var manager = new HashSet<>(verwalter);
        var gast = new HashSet<>(gaeste);
        var zeiten = new HashMap<>(fristen);
        var vertraute = new HashSet<>(trusted);
        var helfer = new HashSet<>(bauhelfer);
        var lagernutzer = new HashSet<>(lager);
        var ausgeschlossen = new HashSet<>(gebannt);
        switch (aktion) {
            case MANAGER -> { if (!ausgeschlossen.contains(spieler)) manager.add(spieler); }
            case UNMANAGER -> manager.remove(spieler);
            case GUEST -> { if (!ausgeschlossen.contains(spieler)) gast.add(spieler); }
            case UNGUEST -> gast.remove(spieler);
            case LEAVE -> {
                manager.remove(spieler);
                gast.remove(spieler);
                vertraute.remove(spieler);
                helfer.remove(spieler);
                lagernutzer.remove(spieler);
            }
            case TRUST -> {
                ausgeschlossen.remove(spieler);
                helfer.remove(spieler);
                vertraute.add(spieler);
            }
            case UNTRUST -> vertraute.remove(spieler);
            case ADD -> {
                if (!vertraute.contains(spieler) && !ausgeschlossen.contains(spieler)) {
                    helfer.add(spieler);
                }
            }
            case UNADD -> helfer.remove(spieler);
            case STORAGE -> {
                if (!ausgeschlossen.contains(spieler)) {
                    lagernutzer.add(spieler);
                }
            }
            case UNSTORE -> lagernutzer.remove(spieler);
            case DENY -> {
                manager.remove(spieler);
                gast.remove(spieler);
                vertraute.remove(spieler);
                helfer.remove(spieler);
                lagernutzer.remove(spieler);
                ausgeschlossen.add(spieler);
            }
            case UNDENY -> ausgeschlossen.remove(spieler);
        }
        var rollen = Map.of("TRUST", vertraute, "ADD", helfer, "STORE", lagernutzer,
                "DENY", ausgeschlossen, "MANAGER", manager, "GUEST", gast);
        for (var eintrag : rollen.entrySet()) {
            String name = eintrag.getKey(), key = name + ":" + spieler;
            if (!eintrag.getValue().contains(spieler)) zeiten.remove(key);
            else if (name.equals(aktion == Plot.RollenAktion.STORAGE ? "STORE" : aktion.name())) {
                if (bis == 0) zeiten.remove(key);
                else zeiten.put(key, bis);
            }
        }
        return new PlotRechte(vertraute, helfer, lagernutzer, ausgeschlossen, besucher, manager, gast, zeiten, optionen);
    }

    public PlotRechte mitBesucherRecht(BesucherRecht recht, boolean erlaubt) {
        var neu = new HashMap<>(regeln());
        neu.put(recht.name().toLowerCase(java.util.Locale.ROOT), erlaubt);
        return mitOptionen(optionen.mitRegeln(neu));
    }

    public PlotRechte vereinigtMit(PlotRechte andere) {
        var ausgeschlossen = new HashSet<>(gebannt);
        ausgeschlossen.addAll(andere.gebannt);
        var gemeinsam = new PlotRechte(gemeinsame(trusted, andere.trusted), gemeinsame(bauhelfer, andere.bauhelfer),
                gemeinsame(lager, andere.lager), ausgeschlossen, gemeinsame(besucher, andere.besucher),
                gemeinsame(verwalter, andere.verwalter), gemeinsame(gaeste, andere.gaeste), Map.of(),
                optionen.mitRegeln(regeln()).vereinigen(andere.optionen.mitRegeln(andere.regeln())));
        var zeiten = new HashMap<>(fristen);
        andere.fristen.forEach((key, wert) -> zeiten.merge(key, wert, key.startsWith("DENY:") ? Long::max : Long::min));
        zeiten.keySet().removeIf(key -> {
            String[] teile = key.split(":");
            UUID id = UUID.fromString(teile[1]);
            return switch (teile[0]) {
                case "DENY" -> gebannt.contains(id) && !fristen.containsKey(key)
                        || andere.gebannt.contains(id) && !andere.fristen.containsKey(key);
                case "TRUST" -> !gemeinsam.trusted.contains(id);
                case "ADD" -> !gemeinsam.bauhelfer.contains(id);
                case "STORE" -> !gemeinsam.lager.contains(id);
                case "MANAGER" -> !gemeinsam.verwalter.contains(id);
                default -> !gemeinsam.gaeste.contains(id);
            };
        });
        return new PlotRechte(gemeinsam.trusted, gemeinsam.bauhelfer, gemeinsam.lager, ausgeschlossen,
                gemeinsam.besucher, gemeinsam.verwalter, gemeinsam.gaeste, zeiten, gemeinsam.optionen);
    }

    private static <T> Set<T> gemeinsame(Set<T> a, Set<T> b) {
        var gemeinsam = new HashSet<>(a);
        gemeinsam.retainAll(b);
        return gemeinsam;
    }

    public enum BesucherRecht {
        DOORS, SWITCHES
    }
}
