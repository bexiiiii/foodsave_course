package kz.foodsave.boxservice.application;

import kz.foodsave.boxservice.api.dto.BoxDtos;
import kz.foodsave.boxservice.domain.Box;
import kz.foodsave.boxservice.domain.PricingMode;
import kz.foodsave.shared.domain.exception.FoodSaveException;
import kz.foodsave.boxservice.domain.BoxRepository;
import kz.foodsave.boxservice.domain.BoxReservation;
import kz.foodsave.boxservice.domain.BoxReservationRepository;
import kz.foodsave.boxservice.grpc.PartnerCategoryClient;
import kz.foodsave.shared.messaging.EventPublisher;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.redisson.api.RLock;
import org.redisson.api.RedissonClient;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Optional;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class BoxServiceReserveTest {

    @Mock BoxRepository boxes;
    @Mock BoxReservationRepository reservations;
    @Mock RedissonClient redisson;
    @Mock EventPublisher events;
    @Mock RLock lock;
    @Mock BoxHistoryRecorder history;
    @Mock BoxVisibilityService visibility;
    @Mock PartnerCategoryClient partnerDirectory;

    @InjectMocks BoxService service;

    private Box box;
    private UUID boxId;
    private UUID orderId;

    @BeforeEach
    void setup() throws Exception {
        boxId = UUID.randomUUID();
        orderId = UUID.randomUUID();
        box = new Box(
                UUID.randomUUID(), "Surprise bag", new BigDecimal("5000"), 5,
                Instant.now().plusSeconds(3600), Instant.now().plusSeconds(7200));
        // обеспечиваем стабильный id для look-ups
        var idField = Box.class.getDeclaredField("id");
        idField.setAccessible(true);
        idField.set(box, boxId);

        lenient().when(redisson.getLock(anyString())).thenReturn(lock);
        lenient().when(lock.tryLock(anyLong(), anyLong(), any(TimeUnit.class))).thenReturn(true);
        lenient().when(lock.isHeldByCurrentThread()).thenReturn(true);
        lenient().when(visibility.isVisibleToCustomer(boxId)).thenReturn(true);
    }

    @Test
    void reserve_happyPath_decrementsQuantityAndSavesReservation() {
        when(reservations.findByBoxIdAndOrderId(boxId, orderId)).thenReturn(Optional.empty());
        when(boxes.findByIdForUpdate(boxId)).thenReturn(Optional.of(box));

        BoxService.ReserveResult r = service.reserve(boxId, orderId, 2);

        assertThat(r.success()).isTrue();
        assertThat(r.remainingQuantity()).isEqualTo(3);
        assertThat(box.getQuantityAvailable()).isEqualTo(3);
        verify(reservations, times(1)).save(any(BoxReservation.class));
        verify(history).quantityChanged(box, 5, 3, "ORDER_RESERVATION:" + orderId);
        verify(lock).unlock();
    }

    @Test
    void reserve_idempotent_repeatedCallWithSameOrderIdIsNoOp() {
        BoxReservation existing = new BoxReservation(boxId, orderId, 2);
        when(reservations.findByBoxIdAndOrderId(boxId, orderId)).thenReturn(Optional.of(existing));
        lenient().when(boxes.findById(boxId)).thenReturn(Optional.of(box));

        BoxService.ReserveResult r = service.reserve(boxId, orderId, 2);

        assertThat(r.success()).isTrue();
        // Лок не запрашивался — early return
        verify(redisson, never()).getLock(anyString());
        verify(boxes, never()).findByIdForUpdate(any());
        verify(reservations, never()).save(any());
    }

    @Test
    void adminInventoryIncludesBoxesOutsideTheCustomerFeed() {
        var pageable = PageRequest.of(0, 50);
        when(boxes.findAllByOrderByCreatedAtDesc(pageable)).thenReturn(new PageImpl<>(List.of(box), pageable, 1));

        assertThat(service.listForAdmin(null, pageable).getContent()).containsExactly(box);

        verify(boxes).findAllByOrderByCreatedAtDesc(pageable);
    }

    @Test
    void reserve_rejectsBoxThatIsNoLongerVisibleToCustomer() {
        when(reservations.findByBoxIdAndOrderId(boxId, orderId)).thenReturn(Optional.empty());
        when(boxes.findByIdForUpdate(boxId)).thenReturn(Optional.of(box));
        when(visibility.isVisibleToCustomer(boxId)).thenReturn(false);

        BoxService.ReserveResult r = service.reserve(boxId, orderId, 2);

        assertThat(r.success()).isFalse();
        assertThat(r.error()).contains("no longer available");
        assertThat(box.getQuantityAvailable()).isEqualTo(5);
        verify(reservations, never()).save(any());
        verify(lock).unlock();
    }

    @Test
    void reserve_failsWhenInsufficientStock() {
        when(reservations.findByBoxIdAndOrderId(boxId, orderId)).thenReturn(Optional.empty());
        when(boxes.findByIdForUpdate(boxId)).thenReturn(Optional.of(box));

        BoxService.ReserveResult r = service.reserve(boxId, orderId, 10);

        assertThat(r.success()).isFalse();
        assertThat(r.error()).contains("Insufficient stock");
        assertThat(box.getQuantityAvailable()).isEqualTo(5); // не изменился
        verify(reservations, never()).save(any());
        verify(lock).unlock();
    }

    @Test
    void reserve_failsWhenLockNotAcquired() throws Exception {
        when(reservations.findByBoxIdAndOrderId(boxId, orderId)).thenReturn(Optional.empty());
        when(lock.tryLock(anyLong(), anyLong(), any(TimeUnit.class))).thenReturn(false);

        BoxService.ReserveResult r = service.reserve(boxId, orderId, 2);

        assertThat(r.success()).isFalse();
        assertThat(r.error()).contains("Could not acquire lock");
        verify(boxes, never()).findByIdForUpdate(any());
    }

    @Test
    void reserve_rejectsZeroOrNegativeQuantity() {
        assertThat(service.reserve(boxId, orderId, 0).success()).isFalse();
        assertThat(service.reserve(boxId, orderId, -1).success()).isFalse();
        verify(redisson, never()).getLock(anyString());
    }

    @Test
    void reserve_secondCheckInsideLock_returnsSuccessIfAlreadyReserved() {
        // first findByBoxIdAndOrderId — empty (race window before lock)
        // second findByBoxIdAndOrderId — active reservation (race winner committed)
        BoxReservation existing = new BoxReservation(boxId, orderId, 2);
        when(reservations.findByBoxIdAndOrderId(boxId, orderId))
                .thenReturn(Optional.empty())
                .thenReturn(Optional.of(existing));
        lenient().when(boxes.findById(boxId)).thenReturn(Optional.of(box));

        BoxService.ReserveResult r = service.reserve(boxId, orderId, 2);

        assertThat(r.success()).isTrue();
        verify(boxes, never()).findByIdForUpdate(any()); // second-check выиграл
        verify(reservations, never()).save(any());
        verify(lock).unlock();
    }

    private static BoxDtos.CreateBoxRequest adminCreate(BigDecimal price, PricingMode mode, BigDecimal discount,
                                                        BigDecimal originalPrice, Boolean hidden) {
        return new BoxDtos.CreateBoxRequest("Сюрприз", null, price, 3,
                Instant.now().plusSeconds(3600), Instant.now().plusSeconds(7200), mode, discount, null,
                List.of(new BoxDtos.BoxItemRequest(null, "Круассан", new BigDecimal("1000"), 2)),
                null, null, null, originalPrice, hidden);
    }

    @Test
    void create_hiddenByAdmin_staysHiddenAndIsNotAnnounced() {
        when(boxes.saveAndFlush(any(Box.class))).thenAnswer(inv -> inv.getArgument(0));

        Box created = service.create(UUID.randomUUID(),
                adminCreate(new BigDecimal("1500"), PricingMode.MANUAL, null, new BigDecimal("3000"), true));

        assertThat(created.isHidden()).isTrue();
        assertThat(created.getOriginalPrice()).isEqualByComparingTo("3000");
        verify(events, never()).publish(anyString(), anyString(), any(), anyString());
    }

    @Test
    void create_percentageWithOriginalPrice_discountsOriginalNotItemsSum() {
        when(boxes.saveAndFlush(any(Box.class))).thenAnswer(inv -> inv.getArgument(0));

        Box created = service.create(UUID.randomUUID(),
                adminCreate(BigDecimal.ZERO, PricingMode.PERCENTAGE, new BigDecimal("40"), new BigDecimal("5000"), null));

        assertThat(created.getPrice()).isEqualByComparingTo("3000");
        assertThat(created.isHidden()).isFalse();
        verify(events).publish(anyString(), anyString(), any(), anyString());
    }

    @Test
    void create_originalPriceBelowPrice_isRejected() {
        assertThatThrownBy(() -> service.create(UUID.randomUUID(),
                adminCreate(new BigDecimal("2000"), PricingMode.MANUAL, null, new BigDecimal("1000"), null)))
                .isInstanceOf(FoodSaveException.class);
        verify(boxes, never()).saveAndFlush(any());
    }

    @Test
    void update_switchesPricingModeAndOriginalPrice() {
        when(boxes.findById(boxId)).thenReturn(Optional.of(box));
        var req = new BoxDtos.UpdateBoxRequest(null, null, null, null, null, null, null,
                new BigDecimal("50"), null, null, null, null, PricingMode.PERCENTAGE, new BigDecimal("8000"));

        Box updated = service.update(box.getPartnerId(), boxId, req);

        assertThat(updated.getPricingMode()).isEqualTo(PricingMode.PERCENTAGE);
        assertThat(updated.getPrice()).isEqualByComparingTo("4000");
    }
}
