package de.officecompanion.stage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class StageToolTest {

    @Test
    void numbersBecomeNumbersAndFeedTheChart() {
        var card = StageTool.parse(Map.of(
                "title", "Largest cities",
                "chart", "bar",
                "columns", List.of("City", "Population (millions)", "Country"),
                "rows", List.of(List.of("Tokyo", "37.4", "Japan"), List.of("Delhi", 32.9, "India"), List.of("Shanghai", "29,2", "China"))));
        assertThat(card.display()).isEqualTo("both");
        assertThat(card.series()).containsExactly("Population (millions)");
        assertThat(card.rows().getFirst()).containsExactly("Tokyo", 37.4, "Japan");
        assertThat(card.rows().get(1).get(1)).isEqualTo(32.9);
        assertThat(card.rows().get(2).get(1)).isEqualTo(29.2);
    }

    @Test
    void rowsSentAsJsonTextAreAccepted() {
        var card = StageTool.parse(Map.of("title", "Scores", "columns", "[\"Team\",\"Points\"]",
                "rows", "[[\"Red\",\"12\"],[\"Blue\",\"9\"]]"));
        assertThat(card.columns()).containsExactly("Team", "Points");
        assertThat(card.rows()).hasSize(2);
        assertThat(card.series()).containsExactly("Points");
    }

    @Test
    void withoutNumbersOnlyATableIsShown() {
        var card = StageTool.parse(Map.of("title", "Steps", "display", "chart", "columns", List.of("Step", "What"),
                "rows", List.of(List.of("1", "Open the door"), List.of("2", "Sit down"))));
        assertThat(card.display()).isEqualTo("table");
        assertThat(card.series()).isEmpty();
    }

    @Test
    void pieShowsOneQuantityAndLimitsApply() {
        var rows = new java.util.ArrayList<List<Object>>();
        for (int i = 0; i < 100; i++) {
            rows.add(List.of("Item " + i, String.valueOf(i), String.valueOf(2 * i)));
        }
        var card = StageTool.parse(Map.of("title", "Shares", "chart", "pie", "columns", List.of("Item", "A", "B"), "rows", rows));
        assertThat(card.series()).containsExactly("A");
        assertThat(card.rows()).hasSize(StageTool.MAX_ROWS);
    }

    @Test
    void missingPartsAreExplainedToTheModel() {
        assertThatThrownBy(() -> StageTool.parse(Map.of("columns", List.of("A"), "rows", List.of(List.of("x")))))
                .hasMessageContaining("title");
        assertThatThrownBy(() -> StageTool.parse(Map.of("title", "T", "columns", List.of("A"), "rows", List.of())))
                .hasMessageContaining("at least one row");
    }

    @Test
    void rowsAsObjectsOrTextAreReadToo() {
        var objects = StageTool.parse(Map.of("title", "Population", "columns", List.of("City", "Population"),
                "rows", List.of(Map.of("City", "Berlin", "Population", 3.85), Map.of("city", "Hamburg", "population", "1.9"))));
        assertThat(objects.rows()).containsExactly(List.of("Berlin", 3.85), List.of("Hamburg", 1.9));
        assertThat(objects.series()).containsExactly("Population");

        var text = StageTool.parse(Map.of("title", "Population", "columns", List.of("City", "Population"),
                "rows", List.of("Berlin, 3.85", "Munich | 1.49", "Cologne: 1,08")));
        assertThat(text.rows()).containsExactly(List.of("Berlin", 3.85), List.of("Munich", 1.49), List.of("Cologne", 1.08));
    }
}
