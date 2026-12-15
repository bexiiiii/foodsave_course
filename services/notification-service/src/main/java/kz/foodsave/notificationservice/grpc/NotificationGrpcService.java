package kz.foodsave.notificationservice.grpc;

import io.grpc.stub.StreamObserver;
import kz.foodsave.notificationservice.application.NotificationService;
import kz.foodsave.notificationservice.domain.Channel;
import kz.foodsave.proto.notification.BulkPushRequest;
import kz.foodsave.proto.notification.BulkSendResult;
import kz.foodsave.proto.notification.NotificationServiceGrpc;
import kz.foodsave.proto.notification.SendRequest;
import kz.foodsave.proto.notification.SendResult;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

@Component
public class NotificationGrpcService extends NotificationServiceGrpc.NotificationServiceImplBase {

    private final NotificationService notifications;

    public NotificationGrpcService(NotificationService notifications) {
        this.notifications = notifications;
    }

    @Override
    public void sendNotification(SendRequest req, StreamObserver<SendResult> obs) {
        Channel channel = mapChannel(req.getChannel());
        String overrideTarget = req.getParamsMap().getOrDefault("__target", null);
        NotificationService.Result r = notifications.send(
                channel,
                UUID.fromString(req.getUserId()),
                req.getTemplateId(),
                req.getParamsMap(),
                req.getLocale(),
                overrideTarget
        );
        obs.onNext(SendResult.newBuilder()
                .setSuccess(r.success())
                .setMessageId(r.messageId() == null ? "" : r.messageId())
                .setError(r.error() == null ? "" : r.error())
                .build());
        obs.onCompleted();
    }

    @Override
    public void sendBulkPush(BulkPushRequest req, StreamObserver<BulkSendResult> obs) {
        List<UUID> ids = new ArrayList<>(req.getUserIdsCount());
        for (String s : req.getUserIdsList()) ids.add(UUID.fromString(s));
        NotificationService.BulkResult r = notifications.bulkPush(ids, req.getTitle(), req.getBody());
        obs.onNext(BulkSendResult.newBuilder().setSent(r.sent()).setFailed(r.failed()).build());
        obs.onCompleted();
    }

    private static Channel mapChannel(kz.foodsave.proto.notification.NotificationChannel c) {
        return switch (c) {
            case PUSH -> Channel.PUSH;
            case SMS  -> Channel.SMS;
            case EMAIL -> Channel.EMAIL;
            default -> Channel.PUSH;
        };
    }
}
