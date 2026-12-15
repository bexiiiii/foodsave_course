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
@Table(name = "admin_roles", schema = "admin_platform")
public class AdminRole implements SoftDeletable {

    @Id
    private UUID id;

    @Column(nullable = false, length = 64, unique = true)
    private String name;

    @Column(name = "super_admin", nullable = false)
    private boolean superAdmin = false;

    @Column(name = "built_in", nullable = false)
    private boolean builtIn = false;

    @Column(length = 500)
    private String description;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt = Instant.now();


    @Embedded
    private SoftDeletion deletion = new SoftDeletion();

    protected AdminRole() {}

    public AdminRole(String name, boolean superAdmin, boolean builtIn) {
        this.id = UUID.randomUUID();
        this.name = name;
        this.superAdmin = superAdmin;
        this.builtIn = builtIn;
        this.createdAt = Instant.now();
    }

    public void rename(String name) { this.name = name; }
    public void setDescription(String description) { this.description = description; }

    public UUID getId() { return id; }
    public String getName() { return name; }
    public boolean isSuperAdmin() { return superAdmin; }
    public boolean isBuiltIn() { return builtIn; }
    public String getDescription() { return description; }
    public Instant getCreatedAt() { return createdAt; }

    /** Hibernate отдаёт null вместо пустого @Embedded — подменяем пустой отметкой. */
    @Override
    public SoftDeletion deletion() {
        if (deletion == null) deletion = new SoftDeletion();
        return deletion;
    }
}
