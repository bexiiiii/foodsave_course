package kz.foodsave.partnerservice.api;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.List;
import kz.foodsave.partnerservice.application.CuisineCategoryService;
import kz.foodsave.partnerservice.domain.CuisineCategory;
import org.junit.jupiter.api.Test;

class CuisineCategoryControllerTest {

    @Test
    void adminCatalogKeepsHiddenCategoriesAndFiltersByKind() {
        CuisineCategoryService service = mock(CuisineCategoryService.class);
        CuisineCategory visible = category("bakery", "Пекарня", "ESTABLISHMENT", false);
        CuisineCategory hidden = category("archived-cafe", "Архивное кафе", "ESTABLISHMENT", true);
        CuisineCategory dish = category("desserts", "Десерты", "DISH", false);
        when(service.listAll()).thenReturn(List.of(visible, hidden, dish));

        var response = new CuisineCategoryController(service).listAdmin("ESTABLISHMENT");

        assertEquals(2, response.getBody().size());
        assertEquals("bakery", response.getBody().getFirst().slug());
        assertEquals("Пекарня", response.getBody().getFirst().name().get("ru"));
        assertFalse(response.getBody().getFirst().hidden());
        assertTrue(response.getBody().get(1).hidden());
    }

    private CuisineCategory category(String slug, String name, String kind, boolean hidden) {
        CuisineCategory category = mock(CuisineCategory.class);
        when(category.getSlug()).thenReturn(slug);
        when(category.getName()).thenReturn(name);
        when(category.getNameKz()).thenReturn(name);
        when(category.getNameEn()).thenReturn(name);
        when(category.getKind()).thenReturn(kind);
        when(category.getIconUrl()).thenReturn(null);
        when(category.getParentSlug()).thenReturn(null);
        when(category.getSortOrder()).thenReturn(0);
        when(category.isHidden()).thenReturn(hidden);
        return category;
    }
}
