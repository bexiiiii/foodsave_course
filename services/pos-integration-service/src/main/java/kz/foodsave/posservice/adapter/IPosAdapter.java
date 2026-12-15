package kz.foodsave.posservice.adapter;

import java.util.List;

public interface IPosAdapter {

    String getName();

    /**
     * Загружает дерево категорий меню из POS.
     * Для адаптеров, которые не различают категории, возвращает пустой список.
     */
    default List<PosCategory> fetchCategories(String credentialsJson) throws PosException {
        return List.of();
    }

    /**
     * Загружает все позиции меню из POS — с описанием, картинкой, весом, остатком, модификаторами.
     */
    List<PosMenuItem> fetchMenu(String credentialsJson) throws PosException;

    /**
     * Проверяет валидность учётных данных без загрузки полного меню.
     */
    default boolean testConnection(String credentialsJson) {
        try {
            verifyConnection(credentialsJson);
            return true;
        } catch (RuntimeException e) {
            return false;
        }
    }

    /**
     * Реально авторизуется в кассе. Ничего не возвращает при успехе, иначе бросает
     * {@link PosException} с текстом для заведения: «Неверный логин или пароль»,
     * «Сервер кассы не отвечает» и т.п. (см. {@link PosException.Kind}).
     */
    void verifyConnection(String credentialsJson) throws PosException;

    /**
     * Дополнительный метод для адаптеров, поддерживающих webhook-подписку
     * (Poster может слать `transaction.added`, `incoming_order.added`, `menu.updated`).
     * Возвращает true, если подписка успешно создана/обновлена.
     */
    default boolean ensureWebhookSubscription(String credentialsJson, String callbackUrl) {
        return false;
    }
}
