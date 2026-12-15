package kz.foodsave.shared.grpc;

import io.grpc.ForwardingServerCallListener;
import io.grpc.Metadata;
import io.grpc.ServerCall;
import io.grpc.ServerCallHandler;
import io.grpc.ServerInterceptor;
import org.slf4j.MDC;

import java.util.UUID;

public class TracingServerInterceptor implements ServerInterceptor {

    private static final Metadata.Key<String> TRACE_ID =
            Metadata.Key.of("x-request-id", Metadata.ASCII_STRING_MARSHALLER);

    @Override
    public <ReqT, RespT> ServerCall.Listener<ReqT> interceptCall(
            ServerCall<ReqT, RespT> call, Metadata headers, ServerCallHandler<ReqT, RespT> next) {
        String traceId = headers.get(TRACE_ID);
        if (traceId == null) traceId = UUID.randomUUID().toString();
        MDC.put("traceId", traceId);
        try {
            return new ForwardingServerCallListener.SimpleForwardingServerCallListener<>(next.startCall(call, headers)) {
                @Override
                public void onComplete() {
                    MDC.clear();
                    super.onComplete();
                }
                @Override
                public void onCancel() {
                    MDC.clear();
                    super.onCancel();
                }
            };
        } catch (RuntimeException e) {
            MDC.clear();
            throw e;
        }
    }
}
