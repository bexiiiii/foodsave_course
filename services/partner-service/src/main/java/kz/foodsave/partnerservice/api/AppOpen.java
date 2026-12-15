package kz.foodsave.partnerservice.api;

/**
 * Скрипт на странице «Поделиться», который сразу уводит в приложение.
 *
 * <p>Основной путь — App Links / Universal Links: при правильно настроенных
 * {@code assetlinks.json} и {@code apple-app-site-association} браузер вообще
 * не открывается. Этот скрипт — страховка для Android, когда ссылка всё же
 * открылась в браузере (например, во встроенном браузере мессенджера):
 * intent-ссылка открывает приложение, а если его нет — возвращает на эту же
 * страницу с {@code ?web=1}. На iOS так делать нельзя: переход по
 * {@code foodsave://} без установленного приложения показывает ошибку Safari,
 * поэтому там остаётся кнопка «Открыть в приложении».</p>
 */
final class AppOpen {

    private AppOpen() {}

    static String script(String deepLink, String androidPackage) {
        if (deepLink == null || !deepLink.startsWith("foodsave://")
                || androidPackage == null || androidPackage.isBlank()
                || !androidPackage.matches("[A-Za-z0-9_.]+")) {
            return "";
        }
        String path = deepLink.substring("foodsave://".length()).replaceAll("[^A-Za-z0-9/_\\-]", "");
        return "<script>(function(){"
                + "if(/[?&]web=1/.test(location.search))return;"
                + "if(!/Android/i.test(navigator.userAgent||''))return;"
                + "var fb=location.origin+location.pathname+'?web=1';"
                + "location.replace('intent://" + path + "#Intent;scheme=foodsave;package=" + androidPackage
                + ";S.browser_fallback_url='+encodeURIComponent(fb)+';end');"
                + "})();</script>";
    }
}
