package kz.foodsave.posservice.grpc;

import io.grpc.Status;
import io.grpc.stub.StreamObserver;
import kz.foodsave.posservice.application.PosSyncService;
import kz.foodsave.proto.pos.AdapterTypesResponse;
import kz.foodsave.proto.pos.ConnectionStatus;
import kz.foodsave.proto.pos.GetAdapterTypesRequest;
import kz.foodsave.proto.pos.PosIntegrationServiceGrpc;
import kz.foodsave.proto.pos.SyncMenuRequest;
import kz.foodsave.proto.pos.SyncResult;
import kz.foodsave.proto.pos.TestConnectionRequest;
import kz.foodsave.shared.domain.exception.NotFoundException;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.util.UUID;

@Component
public class PosIntegrationGrpcService extends PosIntegrationServiceGrpc.PosIntegrationServiceImplBase {

    private final PosSyncService sync;

    public PosIntegrationGrpcService(PosSyncService sync) {
        this.sync = sync;
    }

    @Override
    public void syncMenu(SyncMenuRequest req, StreamObserver<SyncResult> obs) {
        try {
            PosSyncService.SyncResult r = sync.syncMenu(UUID.fromString(req.getPartnerId()));
            obs.onNext(SyncResult.newBuilder()
                    .setItemsSynced(r.itemsSynced())
                    .setItemsFailed(r.itemsFailed())
                    .setErrorMessage(r.errorMessage() == null ? "" : r.errorMessage())
                    .build());
            obs.onCompleted();
        } catch (NotFoundException e) {
            obs.onError(Status.NOT_FOUND.withDescription(e.getMessage()).asRuntimeException());
        } catch (IllegalArgumentException e) {
            obs.onError(Status.INVALID_ARGUMENT.asRuntimeException());
        }
    }

    @Override
    public void testConnection(TestConnectionRequest req, StreamObserver<ConnectionStatus> obs) {
        String json = req.getEncryptedCredentials().toString(StandardCharsets.UTF_8);
        boolean ok = sync.testConnection(req.getAdapterName(), json);
        obs.onNext(ConnectionStatus.newBuilder()
                .setOk(ok)
                .setMessage(ok ? "ok" : "connection failed")
                .build());
        obs.onCompleted();
    }

    @Override
    public void getAdapterTypes(GetAdapterTypesRequest req, StreamObserver<AdapterTypesResponse> obs) {
        AdapterTypesResponse.Builder b = AdapterTypesResponse.newBuilder();
        sync.adapterNames().forEach(b::addAdapterNames);
        obs.onNext(b.build());
        obs.onCompleted();
    }
}
