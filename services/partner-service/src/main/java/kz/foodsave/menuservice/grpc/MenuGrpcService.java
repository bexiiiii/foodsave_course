package kz.foodsave.menuservice.grpc;

import io.grpc.Status;
import io.grpc.stub.StreamObserver;
import kz.foodsave.menuservice.application.MenuService;
import kz.foodsave.menuservice.domain.MenuItem;
import kz.foodsave.proto.menu.GetLowStockRequest;
import kz.foodsave.proto.menu.GetMenuItemRequest;
import kz.foodsave.proto.menu.GetMenuItemsRequest;
import kz.foodsave.proto.menu.MenuItemResponse;
import kz.foodsave.proto.menu.MenuItemsResponse;
import kz.foodsave.proto.menu.MenuServiceGrpc;
import kz.foodsave.shared.domain.exception.NotFoundException;
import org.springframework.stereotype.Component;

import java.util.UUID;

@Component
public class MenuGrpcService extends MenuServiceGrpc.MenuServiceImplBase {

    private final MenuService menu;

    public MenuGrpcService(MenuService menu) {
        this.menu = menu;
    }

    @Override
    public void getMenuItems(GetMenuItemsRequest req, StreamObserver<MenuItemsResponse> obs) {
        MenuItemsResponse.Builder b = MenuItemsResponse.newBuilder();
        menu.list(UUID.fromString(req.getPartnerId())).forEach(m -> b.addItems(toProto(m)));
        obs.onNext(b.build());
        obs.onCompleted();
    }

    @Override
    public void getLowStockItems(GetLowStockRequest req, StreamObserver<MenuItemsResponse> obs) {
        int threshold = req.getThreshold() <= 0 ? 5 : req.getThreshold();
        MenuItemsResponse.Builder b = MenuItemsResponse.newBuilder();
        menu.lowStock(UUID.fromString(req.getPartnerId()), threshold)
                .forEach(m -> b.addItems(toProto(m)));
        obs.onNext(b.build());
        obs.onCompleted();
    }

    @Override
    public void getMenuItem(GetMenuItemRequest req, StreamObserver<MenuItemResponse> obs) {
        try {
            obs.onNext(toProto(menu.byId(UUID.fromString(req.getItemId()))));
            obs.onCompleted();
        } catch (NotFoundException e) {
            obs.onError(Status.NOT_FOUND.withDescription(e.getMessage()).asRuntimeException());
        } catch (IllegalArgumentException e) {
            obs.onError(Status.INVALID_ARGUMENT.asRuntimeException());
        }
    }

    private static MenuItemResponse toProto(MenuItem m) {
        long priceCents = m.getPrice() == null ? 0L
                : m.getPrice().movePointRight(2).longValueExact();
        return MenuItemResponse.newBuilder()
                .setId(m.getId().toString())
                .setPartnerId(m.getPartnerId().toString())
                .setSku(m.getExternalId() == null ? "" : m.getExternalId())
                .setName(m.getName() == null ? "" : m.getName())
                .setLocale("")
                .setPriceCents(priceCents)
                .setIsAvailable(!m.isArchived() && !m.isHidden() && m.getStockQuantity() > 0)
                .setCalories(0)
                .build();
    }
}
