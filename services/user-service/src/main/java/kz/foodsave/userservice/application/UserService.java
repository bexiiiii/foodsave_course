package kz.foodsave.userservice.application;

import kz.foodsave.shared.domain.exception.NotFoundException;
import kz.foodsave.userservice.api.dto.UserDtos;
import kz.foodsave.userservice.domain.UserAccount;
import kz.foodsave.userservice.domain.UserAccountRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;

@Service
@Transactional
public class UserService {

    private final UserAccountRepository repo;
    private final FoodsaveIdGenerator idGen;
    private final CustomerRegisteredPublisher registered;

    public UserService(UserAccountRepository repo, FoodsaveIdGenerator idGen,
                       CustomerRegisteredPublisher registered) {
        this.repo = repo;
        this.idGen = idGen;
        this.registered = registered;
    }

    public UserAccount ensureUser(UUID keycloakId, String phone, String email, String locale) {
        return ensureUser(keycloakId, phone, email, locale, null, null);
    }

    /**
     * Get-or-create профиля. Повторный вызов дозаполняет поля, которые ещё пустые:
     * телефон и имя могут появиться позже входа (регистрация, соцсети, OTP),
     * и профиль не должен оставаться безымянным из-за порядка вызовов.
     */
    @Transactional
    public UserAccount ensureUser(UUID keycloakId, String phone, String email, String locale,
                                  String firstName, String lastName) {
        return ensureUser(keycloakId, phone, email, locale, firstName, lastName, false);
    }

    /** @param restoreDeleted вернуть профиль, удалённый самим человеком (см. {@link UserAccount#restore}) */
    @Transactional
    public UserAccount ensureUser(UUID keycloakId, String phone, String email, String locale,
                                  String firstName, String lastName, boolean restoreDeleted) {
        UserAccount account = repo.findByKeycloakId(keycloakId).orElseGet(() -> {
            String fsId = idGen.next();
            UserAccount created = repo.save(new UserAccount(keycloakId, fsId, phone, email, locale));
            registered.publish(created);
            return created;
        });
        // Отмена удаления — только по явной просьбе auth-service: он проверил, что человек
        // сам удалил аккаунт меньше 30 дней назад и только что подтвердил вход.
        if (restoreDeleted) account.restore();
        // Как и раньше: номер из auth-service пишется, только если своего нет. Здесь не
        // известно, подтверждён ли он SMS (бывает и регистрация по email), поэтому он
        // не вытесняет другие аккаунты и не меняет статус уже вписанного номера.
        if (isBlank(account.getPhone()) && !isBlank(phone)) account.setPhone(phone);
        if (isBlank(account.getEmail()) && !isBlank(email)) account.setEmail(email);
        if (isBlank(account.getFirstName()) && !isBlank(firstName)) account.setFirstName(firstName);
        if (isBlank(account.getLastName()) && !isBlank(lastName)) account.setLastName(lastName);
        return account;
    }

    /** Вход разрешён и по телефону, поэтому auth-service ищет аккаунт по нему. */
    @Transactional(readOnly = true)
    public java.util.Optional<UserAccount> byPhone(String phone) {
        // Неподтверждённый номер (вписан в профиле) входом не служит.
        return isBlank(phone) ? java.util.Optional.empty()
                : repo.findFirstByPhoneAndPhoneVerifiedTrueOrderByCreatedAtAsc(phone.trim());
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    @Transactional
    public UserAccount byKeycloakId(UUID keycloakId) {
        return repo.findByKeycloakId(keycloakId)
                .orElseGet(() -> {
                    var jwt = kz.foodsave.shared.security.SecurityUtils.currentJwt()
                            .filter(token -> keycloakId.toString().equals(token.getSubject()))
                            .orElseThrow(() -> new NotFoundException("User", keycloakId.toString()));
                    String locale = jwt.getClaimAsString("locale");
                    if (locale == null || !java.util.Set.of("ru", "kz", "kk", "en").contains(locale)) locale = "ru";
                    int inserted = repo.createFromIdentityIfAbsent(UUID.randomUUID(), keycloakId, idGen.next(),
                            jwt.getClaimAsString("phone_number"), jwt.getClaimAsString("email"),
                            jwt.getClaimAsString("given_name"), jwt.getClaimAsString("family_name"), locale);
                    UserAccount account = repo.findByKeycloakId(keycloakId).orElseThrow();
                    if (inserted > 0) registered.publish(account);
                    return account;
                });
    }

    @Transactional(readOnly = true)
    public UserAccount byId(UUID id) {
        return repo.findById(id).orElseThrow(() -> new NotFoundException("User", id.toString()));
    }

    @Transactional(readOnly = true)
    public List<UserAccount> byIds(List<UUID> ids) {
        return ids.isEmpty() ? List.of() : repo.findByAnyId(ids);
    }

    public UserAccount updateProfile(UUID keycloakId, UserDtos.UpdateProfileRequest req) {
        UserAccount u = byKeycloakId(keycloakId);
        if (req.firstName() != null) u.setFirstName(req.firstName());
        if (req.lastName() != null) u.setLastName(req.lastName());
        if (req.email() != null) u.setEmail(req.email());
        if (req.locale() != null) u.setLocale(req.locale());
        if (req.phone() != null) setContactPhone(u, req.phone());
        return u;
    }

    /**
     * Номер для связи по заказам, без SMS-кода (SMS пока не отправляются). Сохраняется
     * неподтверждённым; занятый другим аккаунтом номер не принимаем.
     */
    public void setContactPhone(UserAccount u, String raw) {
        // Номер, подтверждённый SMS (им входят), здесь не меняется — только через step-up + OTP.
        if (u.isPhoneVerified() && !isBlank(u.getPhone())) {
            if (last10(u.getPhone()).equals(last10(raw))) return;
            throw new kz.foodsave.shared.domain.exception.FoodSaveException("PHONE_LOCKED",
                    "Подтверждённый номер меняется через поддержку");
        }
        String digits = raw.replaceAll("\\D", "");
        if (digits.isEmpty()) {
            if (!u.isPhoneVerified()) u.setPhone(null);
            return;
        }
        if (digits.length() == 11 && digits.startsWith("8")) digits = "7" + digits.substring(1);
        if (digits.length() == 10) digits = "7" + digits;
        if (digits.length() != 11 || !digits.startsWith("7")) {
            throw new kz.foodsave.shared.domain.exception.FoodSaveException("INVALID_PHONE",
                    "Введите номер в формате +7 XXX XXX XX XX");
        }
        String phone = "+" + digits;
        if (phone.equals(u.getPhone())) return;
        // Не проверяем, чей это номер: иначе по ответу можно узнать, зарегистрирован ли
        // человек. Неподтверждённый номер — только контакт, входом он не станет.
        u.setPhone(phone);
        u.setPhoneVerified(false);
    }

    /** 8 705…, +7 705…, 705… — один и тот же номер. */
    private static String last10(String phone) {
        String d = phone == null ? "" : phone.replaceAll("\\D", "");
        return d.length() > 10 ? d.substring(d.length() - 10) : d;
    }

    public void softDelete(UUID keycloakId) {
        UserAccount u = byKeycloakId(keycloakId);
        u.softDelete();
    }

    public void updateAvatar(UUID keycloakId, String avatarUrl) {
        byKeycloakId(keycloakId).setAvatarUrl(avatarUrl);
    }
}
