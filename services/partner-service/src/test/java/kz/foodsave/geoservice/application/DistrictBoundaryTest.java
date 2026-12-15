package kz.foodsave.geoservice.application;

import kz.foodsave.shared.domain.exception.FoodSaveException;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class DistrictBoundaryTest {

    private static final String RING = "[[76.9,43.2],[77.0,43.2],[77.0,43.3],[76.9,43.2]]";

    @Test
    void blankMeansNoBoundary() {
        assertThat(DistrictBoundary.normalize(null)).isNull();
        assertThat(DistrictBoundary.normalize("  ")).isNull();
    }

    @Test
    void polygonIsKept() {
        String out = DistrictBoundary.normalize("{\"type\":\"Polygon\",\"coordinates\":[" + RING + "]}");
        assertThat(out).startsWith("{\"type\":\"Polygon\"").contains("76.9");
    }

    @Test
    void featureIsUnwrappedToGeometry() {
        String out = DistrictBoundary.normalize(
                "{\"type\":\"Feature\",\"properties\":{},\"geometry\":{\"type\":\"Polygon\",\"coordinates\":[" + RING + "]}}");
        assertThat(out).startsWith("{\"type\":\"Polygon\"").doesNotContain("Feature");
    }

    @Test
    void featureCollectionOfPolygonsBecomesMultiPolygon() {
        String f = "{\"type\":\"Feature\",\"geometry\":{\"type\":\"Polygon\",\"coordinates\":[" + RING + "]}}";
        String out = DistrictBoundary.normalize("{\"type\":\"FeatureCollection\",\"features\":[" + f + "," + f + "]}");
        assertThat(out).startsWith("{\"type\":\"MultiPolygon\"");
    }

    @Test
    void openRingIsRejected() {
        assertThatThrownBy(() -> DistrictBoundary.normalize(
                "{\"type\":\"Polygon\",\"coordinates\":[[[76.9,43.2],[77.0,43.2],[77.0,43.3],[76.95,43.25]]]}"))
                .isInstanceOf(FoodSaveException.class).hasMessageContaining("не замкнут");
    }

    @Test
    void pointAndGarbageAreRejected() {
        assertThatThrownBy(() -> DistrictBoundary.normalize("{\"type\":\"Point\",\"coordinates\":[76.9,43.2]}"))
                .isInstanceOf(FoodSaveException.class);
        assertThatThrownBy(() -> DistrictBoundary.normalize("not json"))
                .isInstanceOf(FoodSaveException.class);
    }

    @Test
    void swappedLatLngOutOfRangeIsRejected() {
        assertThatThrownBy(() -> DistrictBoundary.normalize(
                "{\"type\":\"Polygon\",\"coordinates\":[[[43.2,176.9],[43.2,177.0],[43.3,177.0],[43.2,176.9]]]}"))
                .isInstanceOf(FoodSaveException.class).hasMessageContaining("диапазона");
    }
}
