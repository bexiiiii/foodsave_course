package kz.foodsave.menuservice.application;

import kz.foodsave.menuservice.api.dto.MenuDtos;
import kz.foodsave.menuservice.domain.MenuItem;
import kz.foodsave.menuservice.domain.MenuItemRepository;
import kz.foodsave.menuservice.domain.MenuSource;
import kz.foodsave.shared.domain.exception.FoodSaveException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Простой CSV импорт. Колонки (заголовок обязателен):
 * external_id,name,description,category,price,stock_quantity,image_url
 */
@Component
public class CsvMenuImporter {

    private final MenuItemRepository repo;

    public CsvMenuImporter(MenuItemRepository repo) {
        this.repo = repo;
    }

    @Transactional
    public MenuDtos.ImportSummary importCsv(UUID partnerId, InputStream input) {
        int created = 0, updated = 0, failed = 0;
        try (BufferedReader br = new BufferedReader(new InputStreamReader(input, StandardCharsets.UTF_8))) {
            String header = br.readLine();
            if (header == null) throw new FoodSaveException("BAD_REQUEST", "Empty CSV");
            Map<String, Integer> idx = headerIndex(header);

            String line;
            while ((line = br.readLine()) != null) {
                if (line.isBlank()) continue;
                try {
                    String[] cols = parseLine(line);
                    String externalId = get(cols, idx, "external_id");
                    String name = get(cols, idx, "name");
                    if (name == null || name.isBlank()) { failed++; continue; }

                    BigDecimal price = parsePrice(get(cols, idx, "price"));
                    int stock = parseInt(get(cols, idx, "stock_quantity"));

                    MenuItem existing = (externalId != null && !externalId.isBlank())
                            ? repo.findByPartnerIdAndExternalId(partnerId, externalId).orElse(null)
                            : null;

                    if (existing == null) {
                        MenuItem m = new MenuItem(partnerId, name, price, MenuSource.IMPORT);
                        if (externalId != null && !externalId.isBlank()) m.setExternalId(externalId);
                        m.setDescription(get(cols, idx, "description"));
                        m.setCategory(get(cols, idx, "category"));
                        m.setImageUrl(get(cols, idx, "image_url"));
                        m.setStockQuantity(stock);
                        repo.save(m);
                        created++;
                    } else {
                        existing.setName(name);
                        existing.setPrice(price);
                        existing.setStockQuantity(stock);
                        existing.setDescription(get(cols, idx, "description"));
                        existing.setCategory(get(cols, idx, "category"));
                        existing.setImageUrl(get(cols, idx, "image_url"));
                        updated++;
                    }
                } catch (RuntimeException e) {
                    failed++;
                }
            }
        } catch (IOException e) {
            throw new FoodSaveException("IO_ERROR", "Failed to read CSV", e);
        }
        return new MenuDtos.ImportSummary(created, updated, failed);
    }

    private static Map<String, Integer> headerIndex(String header) {
        Map<String, Integer> idx = new HashMap<>();
        String[] cols = parseLine(header);
        for (int i = 0; i < cols.length; i++) {
            idx.put(cols[i].trim().toLowerCase(java.util.Locale.ROOT), i);
        }
        return idx;
    }

    private static String[] parseLine(String line) {
        return line.split(",", -1);
    }

    private static String get(String[] cols, Map<String, Integer> idx, String key) {
        Integer i = idx.get(key);
        if (i == null || i >= cols.length) return null;
        String v = cols[i];
        return v == null ? null : v.trim();
    }

    private static BigDecimal parsePrice(String v) {
        if (v == null || v.isBlank()) return BigDecimal.ZERO;
        return new BigDecimal(v.replace(",", "."));
    }

    private static int parseInt(String v) {
        if (v == null || v.isBlank()) return 0;
        return Integer.parseInt(v.trim());
    }
}
