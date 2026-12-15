package kz.foodsave.authservice.application;

public interface SmsSender {
    void send(String phone, String text);
}
