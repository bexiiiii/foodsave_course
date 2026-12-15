package kz.foodsave.posservice.adapter;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AdapterParsingTest {

    private final ObjectMapper mapper = new ObjectMapper();

    private JsonNode json(String s) throws Exception {
        return mapper.readTree(s);
    }

    @Test
    void posterPhotoBecomesAbsoluteJoinposterUrl() throws Exception {
        assertThat(PosterAdapter.parsePhoto(json(
                "{\"photo\":\"/upload/pos_cdb_4/menu/product_1_139.jpg\","
                        + "\"photo_origin\":\"/upload/pos_cdb_4/menu/product_1_139_original.jpg\"}")))
                .isEqualTo("https://joinposter.com/upload/pos_cdb_4/menu/product_1_139_original.jpg");
        assertThat(PosterAdapter.parsePhoto(json("{\"photo\":\"/upload/4/menu/p.jpg\",\"photo_origin\":null}")))
                .isEqualTo("https://joinposter.com/upload/4/menu/p.jpg");
        assertThat(PosterAdapter.parsePhoto(json("{\"photo\":\"\",\"photo_origin\":null}"))).isNull();
    }

    @Test
    void posterPriceComesFromSpotsInKopecks() throws Exception {
        PosterAdapter poster = new PosterAdapter(100);
        assertThat(poster.parseProductPrice(json(
                "{\"spots\":[{\"spot_id\":\"1\",\"price\":\"19000\",\"visible\":\"1\"}]}")))
                .isEqualByComparingTo(new BigDecimal("190.00"));
        assertThat(poster.parseProductPrice(json("{\"price\":{\"1\":\"30000\",\"2\":\"30000\"}}")))
                .isEqualByComparingTo(new BigDecimal("300.00"));
        assertThat(poster.parseProductPrice(json("{\"price\":\"50\"}")))
                .isEqualByComparingTo(new BigDecimal("0.50"));
    }

    @Test
    void iikoImageIsFirstHttpLink() throws Exception {
        assertThat(IikoAdapter.parseImage(json(
                "{\"imageLinks\":[\"\",\"https://images.iiko.services/a.jpg\"]}")))
                .isEqualTo("https://images.iiko.services/a.jpg");
        assertThat(IikoAdapter.parseImage(json("{\"imageLinks\":[]}"))).isNull();
        assertThat(IikoAdapter.parseImage(json("{\"imageLinks\":[\"javascript:alert(1)\"]}"))).isNull();
    }

    @Test
    void iikoRmsUrlNeedsHttpsAndGetsRestoSuffix() {
        assertThat(IikoRmsAdapter.normaliseBaseUrl("https://cafe.iiko.it:443/"))
                .isEqualTo("https://cafe.iiko.it:443/resto");
        assertThat(IikoRmsAdapter.normaliseBaseUrl("https://cafe.iiko.it/resto"))
                .isEqualTo("https://cafe.iiko.it/resto");
        assertThatThrownBy(() -> IikoRmsAdapter.normaliseBaseUrl("http://cafe.iiko.it"))
                .isInstanceOf(PosException.class);
    }
}
