package kz.foodsave.supportservice.grpc;

import io.grpc.stub.StreamObserver;
import kz.foodsave.proto.support.CountQuery;
import kz.foodsave.proto.support.CountResponse;
import kz.foodsave.proto.support.SupportServiceGrpc;
import kz.foodsave.proto.support.UserRef;
import kz.foodsave.supportservice.application.RefundService;
import kz.foodsave.supportservice.application.TicketService;
import org.springframework.stereotype.Component;

import java.util.UUID;

@Component
public class SupportGrpcService extends SupportServiceGrpc.SupportServiceImplBase {

    private final TicketService tickets;
    private final RefundService refunds;

    public SupportGrpcService(TicketService tickets, RefundService refunds) {
        this.tickets = tickets;
        this.refunds = refunds;
    }

    @Override
    public void getTicketCountByUser(UserRef request, StreamObserver<CountResponse> obs) {
        long count = tickets.countByUser(UUID.fromString(request.getUserId()));
        obs.onNext(CountResponse.newBuilder().setCount(count).build());
        obs.onCompleted();
    }

    @Override
    public void countOpenRefunds(CountQuery request, StreamObserver<CountResponse> obs) {
        obs.onNext(CountResponse.newBuilder().setCount(refunds.countOpen()).build());
        obs.onCompleted();
    }

    @Override
    public void countOpenDisputes(CountQuery request, StreamObserver<CountResponse> obs) {
        obs.onNext(CountResponse.newBuilder().setCount(tickets.countOpenDisputes()).build());
        obs.onCompleted();
    }
}
