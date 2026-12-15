package kz.foodsave.adminplatform.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Embedded;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import kz.foodsave.shared.domain.softdelete.SoftDeletable;
import kz.foodsave.shared.domain.softdelete.SoftDeletion;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "admin_users", schema = "admin_platform")
public class AdminUser implements SoftDeletable {

    @Id
    private UUID id;   // keycloak subject

    @Column(nullable = false, length = 255)
    private String email;

    @Column(name = "role_id")
    private UUID roleId;

    @Column(nullable = false, length = 16)
    private String status = "INVITED";   // INVITED, ACTIVE, DEACTIVATED

    @Column(name = "last_active")
    private Instant lastActive;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt = Instant.now();

    @Column(name = "first_name", length = 100)
    private String firstName;

    @Column(name = "last_name", length = 100)
    private String lastName;

    @Column(length = 32)
    private String phone;

    /** Кто из Super Admin завёл администратора. */
    @Column(name = "created_by")
    private UUID createdBy;


    @Embedded
    private SoftDeletion deletion = new SoftDeletion();

    protected AdminUser() {}

    public AdminUser(UUID id, String email, UUID roleId) {
        this.id = id;
        this.email = email;
        this.roleId = roleId;
        this.status = "INVITED";
        this.createdAt = Instant.now();
    }

    public void setRoleId(UUID roleId) { this.roleId = roleId; }
    public void activate() { this.status = "ACTIVE"; this.lastActive = Instant.now(); }
    public void deactivate() { this.status = "DEACTIVATED"; }

    public void setProfile(String firstName, String lastName, String phone) {
        this.firstName = blank(firstName);
        this.lastName = blank(lastName);
        this.phone = blank(phone);
    }
    public void setEmail(String email) { if (email != null && !email.isBlank()) this.email = email.trim().toLowerCase(); }
    public void setCreatedBy(UUID createdBy) { this.createdBy = createdBy; }

    /** «Имя Фамилия», иначе email. */
    public String displayName() {
        String n = ((firstName == null ? "" : firstName) + " " + (lastName == null ? "" : lastName)).trim();
        return n.isEmpty() ? email : n;
    }

    private static String blank(String s) { return s == null || s.isBlank() ? null : s.trim(); }

    public UUID getId() { return id; }
    public String getFirstName() { return firstName; }
    public String getLastName() { return lastName; }
    public String getPhone() { return phone; }
    public UUID getCreatedBy() { return createdBy; }
    public String getEmail() { return email; }
    public UUID getRoleId() { return roleId; }
    public String getStatus() { return status; }
    public Instant getLastActive() { return lastActive; }
    public Instant getCreatedAt() { return createdAt; }

    /** Hibernate отдаёт null вместо пустого @Embedded — подменяем пустой отметкой. */
    @Override
    public SoftDeletion deletion() {
        if (deletion == null) deletion = new SoftDeletion();
        return deletion;
    }
}
