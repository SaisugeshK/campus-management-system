package com.college.reporting;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/** Role dashboard assembled from module contributions; contributors only add what the user may see. */
public final class Dashboard {

    public record Tile(String key, String title, String value, String hint, String link, String tone) {
    }

    public record ListItem(String title, String subtitle, String link, Instant at) {
    }

    public record Panel(String key, String title, List<ListItem> items, String link) {
    }

    public record View(List<Tile> tiles, List<Panel> panels) {
    }

    private final List<Tile> tiles = new ArrayList<>();
    private final List<Panel> panels = new ArrayList<>();

    public Dashboard tile(String key, String title, Object value, String hint, String link) {
        tiles.add(new Tile(key, title, String.valueOf(value), hint, link, null));
        return this;
    }

    public Dashboard alertTile(String key, String title, Object value, String hint, String link, boolean alert) {
        tiles.add(new Tile(key, title, String.valueOf(value), hint, link, alert ? "danger" : null));
        return this;
    }

    public Dashboard panel(String key, String title, List<ListItem> items, String link) {
        panels.add(new Panel(key, title, items, link));
        return this;
    }

    public View view() {
        return new View(List.copyOf(tiles), List.copyOf(panels));
    }
}
