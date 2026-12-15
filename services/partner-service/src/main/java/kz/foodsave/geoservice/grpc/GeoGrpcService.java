package kz.foodsave.geoservice.grpc;

import io.grpc.stub.StreamObserver;
import kz.foodsave.geoservice.api.dto.GeoDtos;
import kz.foodsave.geoservice.application.GeoQueryService;
import kz.foodsave.geoservice.application.GeocodingService;
import kz.foodsave.proto.geo.BoolResponse;
import kz.foodsave.proto.geo.CoordinatesResponse;
import kz.foodsave.proto.geo.GeoFenceRequest;
import kz.foodsave.proto.geo.GeoServiceGrpc;
import kz.foodsave.proto.geo.GeocodeRequest;
import kz.foodsave.proto.geo.NearbyRequest;
import kz.foodsave.proto.geo.PartnerLocation;
import kz.foodsave.proto.geo.PartnerLocationsResponse;
import org.springframework.stereotype.Component;

import java.util.UUID;

@Component
public class GeoGrpcService extends GeoServiceGrpc.GeoServiceImplBase {

    private final GeoQueryService geoQuery;
    private final GeocodingService geocoding;

    public GeoGrpcService(GeoQueryService geoQuery, GeocodingService geocoding) {
        this.geoQuery = geoQuery;
        this.geocoding = geocoding;
    }

    @Override
    public void getNearbyPartners(NearbyRequest req, StreamObserver<PartnerLocationsResponse> obs) {
        UUID cityId = req.getCityId().isBlank() ? null : UUID.fromString(req.getCityId());
        var list = geoQuery.findNearby(req.getLatitude(), req.getLongitude(), req.getRadiusMeters(), cityId);
        PartnerLocationsResponse.Builder b = PartnerLocationsResponse.newBuilder();
        for (var p : list) {
            b.addPartners(PartnerLocation.newBuilder()
                    .setPartnerId(p.partnerId().toString())
                    .setLatitude(p.latitude())
                    .setLongitude(p.longitude())
                    .setDistanceMeters(p.distanceMeters())
                    .build());
        }
        obs.onNext(b.build());
        obs.onCompleted();
    }

    @Override
    public void geocodeAddress(GeocodeRequest req, StreamObserver<CoordinatesResponse> obs) {
        GeoDtos.GeocodeResponse r = geocoding.geocode(req.getAddress());
        obs.onNext(CoordinatesResponse.newBuilder()
                .setLatitude(r.latitude())
                .setLongitude(r.longitude())
                .setFound(r.found())
                .build());
        obs.onCompleted();
    }

    @Override
    public void findZoneSubscribers(kz.foodsave.proto.geo.ZoneSubscribersRequest req,
                                    StreamObserver<kz.foodsave.proto.geo.ZoneSubscribersResponse> obs) {
        var b = kz.foodsave.proto.geo.ZoneSubscribersResponse.newBuilder();
        for (var s : geoQuery.zoneSubscribers(UUID.fromString(req.getPartnerId()))) {
            b.addSubscribers(kz.foodsave.proto.geo.ZoneSubscriber.newBuilder()
                    .setUserId(s.userId().toString())
                    .setSubscriptionId(s.subscriptionId().toString())
                    .setDistanceMeters(s.distanceMeters())
                    .build());
        }
        obs.onNext(b.build());
        obs.onCompleted();
    }

    @Override
    public void isInGeoFence(GeoFenceRequest req, StreamObserver<BoolResponse> obs) {
        boolean inside = geoQuery.isInsideRadius(
                req.getLatitude(), req.getLongitude(),
                req.getCenterLat(), req.getCenterLng(),
                req.getRadiusMeters());
        obs.onNext(BoolResponse.newBuilder().setValue(inside).build());
        obs.onCompleted();
    }
}
