package kz.foodsave.adminplatform.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Table;

import java.io.Serializable;
import java.util.Objects;
import java.util.UUID;

@Entity
@Table(name = "role_permissions", schema = "admin_platform")
@IdClass(RolePermission.Key.class)
public class RolePermission {

    @Id
    @Column(name = "role_id")
    private UUID roleId;

    @Id
    @Column(name = "permission_key", length = 64)
    private String permissionKey;

    protected RolePermission() {}

    public RolePermission(UUID roleId, String permissionKey) {
        this.roleId = roleId;
        this.permissionKey = permissionKey;
    }

    public UUID getRoleId() { return roleId; }
    public String getPermissionKey() { return permissionKey; }

    public static class Key implements Serializable {
        private UUID roleId;
        private String permissionKey;

        public Key() {}
        public Key(UUID roleId, String permissionKey) {
            this.roleId = roleId;
            this.permissionKey = permissionKey;
        }

        @Override
        public boolean equals(Object o) {
            if (this == o) return true;
            if (!(o instanceof Key key)) return false;
            return Objects.equals(roleId, key.roleId) && Objects.equals(permissionKey, key.permissionKey);
        }

        @Override
        public int hashCode() { return Objects.hash(roleId, permissionKey); }
    }
}
