--liquibase formatted sql

--changeset foodsave:adminplatform-permissions-seed
-- Начальная раздача прав встроенным ролям (каталог — PermissionCatalog.java).
-- SUPER_ADMIN и так имеет всё (super_admin = TRUE), строки нужны для наглядности матрицы.
INSERT INTO admin_platform.role_permissions (role_id, permission_key)
SELECT r.id, p.key
FROM admin_platform.admin_roles r
JOIN (VALUES
    ('SUPER_ADMIN', 'user.view'), ('SUPER_ADMIN', 'user.manage'), ('SUPER_ADMIN', 'session.terminate'),
    ('SUPER_ADMIN', 'partner.view'), ('SUPER_ADMIN', 'partner.moderate'), ('SUPER_ADMIN', 'partner.edit'),
    ('SUPER_ADMIN', 'order.view'), ('SUPER_ADMIN', 'support.refund'), ('SUPER_ADMIN', 'support.tickets'),
    ('SUPER_ADMIN', 'finance.view'), ('SUPER_ADMIN', 'finance.reconcile'), ('SUPER_ADMIN', 'finance.adjust'),
    ('SUPER_ADMIN', 'payout.approve'), ('SUPER_ADMIN', 'commission.edit'),
    ('SUPER_ADMIN', 'marketing.campaigns'), ('SUPER_ADMIN', 'content.edit'), ('SUPER_ADMIN', 'loyalty.manage'),
    ('SUPER_ADMIN', 'analytics.view'),
    ('SUPER_ADMIN', 'fraud.manage'), ('SUPER_ADMIN', 'automation.manage'), ('SUPER_ADMIN', 'audit.view'),
    ('SUPER_ADMIN', 'access.manage'),

    ('ADMIN', 'user.view'), ('ADMIN', 'user.manage'),
    ('ADMIN', 'partner.view'), ('ADMIN', 'partner.moderate'), ('ADMIN', 'partner.edit'),
    ('ADMIN', 'order.view'), ('ADMIN', 'support.refund'), ('ADMIN', 'support.tickets'),
    ('ADMIN', 'finance.view'), ('ADMIN', 'finance.reconcile'), ('ADMIN', 'commission.edit'),
    ('ADMIN', 'marketing.campaigns'), ('ADMIN', 'content.edit'), ('ADMIN', 'loyalty.manage'),
    ('ADMIN', 'analytics.view'),
    ('ADMIN', 'fraud.manage'), ('ADMIN', 'automation.manage'), ('ADMIN', 'audit.view'),

    ('FINANCE_MANAGER', 'partner.view'), ('FINANCE_MANAGER', 'order.view'),
    ('FINANCE_MANAGER', 'finance.view'), ('FINANCE_MANAGER', 'finance.reconcile'),
    ('FINANCE_MANAGER', 'finance.adjust'), ('FINANCE_MANAGER', 'payout.approve'),
    ('FINANCE_MANAGER', 'commission.edit'), ('FINANCE_MANAGER', 'analytics.view'),
    ('FINANCE_MANAGER', 'audit.view'),

    ('MARKETING_MANAGER', 'user.view'), ('MARKETING_MANAGER', 'partner.view'),
    ('MARKETING_MANAGER', 'marketing.campaigns'), ('MARKETING_MANAGER', 'content.edit'),
    ('MARKETING_MANAGER', 'loyalty.manage'), ('MARKETING_MANAGER', 'analytics.view'),

    ('SUPPORT_MANAGER', 'user.view'), ('SUPPORT_MANAGER', 'user.manage'),
    ('SUPPORT_MANAGER', 'partner.view'), ('SUPPORT_MANAGER', 'order.view'),
    ('SUPPORT_MANAGER', 'support.refund'), ('SUPPORT_MANAGER', 'support.tickets')
) AS p(role_name, key) ON p.role_name = r.name
ON CONFLICT DO NOTHING;
