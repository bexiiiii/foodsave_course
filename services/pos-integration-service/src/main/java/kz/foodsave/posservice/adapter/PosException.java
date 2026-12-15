package kz.foodsave.posservice.adapter;

/**
 * Ошибка обращения к кассе. {@link Kind} отличает «неверные ключи» и «касса не отвечает»
 * от прочих сбоев, чтобы «Проверить связь» показывало заведению понятную причину.
 */
public class PosException extends RuntimeException {

    public enum Kind { GENERIC, AUTH, UNREACHABLE, BLOCKED }

    private final Kind kind;

    public PosException(String message) { this(Kind.GENERIC, message, null); }
    public PosException(String message, Throwable cause) { this(Kind.GENERIC, message, cause); }
    public PosException(Kind kind, String message) { this(kind, message, null); }

    public PosException(Kind kind, String message, Throwable cause) {
        super(message, cause);
        this.kind = kind == null ? Kind.GENERIC : kind;
    }

    public Kind kind() { return kind; }

    public static PosException auth(String message) { return new PosException(Kind.AUTH, message); }
}
