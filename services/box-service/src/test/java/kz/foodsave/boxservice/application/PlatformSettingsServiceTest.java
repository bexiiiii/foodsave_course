package kz.foodsave.boxservice.application;

import kz.foodsave.boxservice.domain.PlatformSetting;
import kz.foodsave.boxservice.domain.PlatformSettingRepository;
import kz.foodsave.shared.domain.exception.FoodSaveException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Optional;
import java.util.UUID;

import static kz.foodsave.boxservice.application.PlatformSettingsService.DEFAULT_PICKUP_DURATION;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class PlatformSettingsServiceTest {

    @Mock PlatformSettingRepository repo;
    @InjectMocks PlatformSettingsService service;

    @Test
    void missingRowFallsBackToDefault() {
        when(repo.findById(DEFAULT_PICKUP_DURATION)).thenReturn(Optional.empty());
        assertThat(service.defaultPickupDurationMinutes()).isEqualTo(240);
    }

    @Test
    void storedValueIsUsed() {
        when(repo.findById(DEFAULT_PICKUP_DURATION))
                .thenReturn(Optional.of(new PlatformSetting(DEFAULT_PICKUP_DURATION, "180")));
        assertThat(service.defaultPickupDurationMinutes()).isEqualTo(180);
    }

    @Test
    void garbageInDbFallsBackToDefault() {
        when(repo.findById(DEFAULT_PICKUP_DURATION))
                .thenReturn(Optional.of(new PlatformSetting(DEFAULT_PICKUP_DURATION, "abc")));
        assertThat(service.defaultPickupDurationMinutes()).isEqualTo(240);
    }

    @Test
    void updateStoresValueAndAuthor() {
        when(repo.findById(DEFAULT_PICKUP_DURATION)).thenReturn(Optional.empty());
        UUID by = UUID.randomUUID();
        var row = service.update(DEFAULT_PICKUP_DURATION, 120, by, "Админ");
        assertThat(row.value()).isEqualTo(120);
        assertThat(row.updatedBy()).isEqualTo(by);
        assertThat(row.updatedByName()).isEqualTo("Админ");
        verify(repo).save(any(PlatformSetting.class));
    }

    @Test
    void outOfRangeAndUnknownKeyAreRejected() {
        assertThatThrownBy(() -> service.update(DEFAULT_PICKUP_DURATION, 10, null, null))
                .isInstanceOf(FoodSaveException.class);
        assertThatThrownBy(() -> service.update("nope", 100, null, null))
                .isInstanceOf(FoodSaveException.class);
        verify(repo, never()).save(any());
    }
}
