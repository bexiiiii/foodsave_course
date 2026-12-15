--liquibase formatted sql

--changeset foodsave:adminplatform-roles-description
-- Описание роли для вкладки «Роли» в админке.
ALTER TABLE admin_platform.admin_roles ADD COLUMN IF NOT EXISTS description VARCHAR(500);

UPDATE admin_platform.admin_roles SET description = CASE name
    WHEN 'SUPER_ADMIN' THEN 'Полный доступ, включая роли и доступы. Ограничить нельзя.'
    WHEN 'ADMIN' THEN 'Все разделы админки, кроме управления ролями.'
    WHEN 'FINANCE_MANAGER' THEN 'Финансы, выплаты, комиссии и сверка.'
    WHEN 'MARKETING_MANAGER' THEN 'Кампании, рассылки, бонусы и контент.'
    WHEN 'SUPPORT_MANAGER' THEN 'Обращения, возвраты и покупатели.'
    ELSE description END
WHERE description IS NULL;

CREATE INDEX IF NOT EXISTS ix_admin_users_role ON admin_platform.admin_users (role_id);

--changeset foodsave:adminplatform-permissions-catalog-v2
-- Каталог прав расширен до view/edit/danger по каждому разделу (PermissionCatalog.java),
-- а шлюз теперь проверяет права на каждом /api/v1/admin/** запросе.
-- Встроенный ADMIN получает всё, кроме управления ролями (access.manage), — так он
-- сохраняет нынешний доступ: раньше шлюз пускал его везде по роли Keycloak.
-- SUPER_ADMIN проверку не проходит вовсе (super_admin = TRUE), строки — для матрицы.
INSERT INTO admin_platform.role_permissions (role_id, permission_key)
SELECT r.id, k.key
FROM admin_platform.admin_roles r
CROSS JOIN (VALUES
    ('order.view'), ('order.edit'), ('order.cancel'), ('refund.view'), ('refund.edit'), ('support.refund'),
    ('support.view'), ('support.tickets'), ('user.view'), ('user.edit'), ('user.manage'), ('session.terminate'),
    ('partner.view'), ('partner.edit'), ('partner.suspend'), ('partner.moderate'), ('partner.impersonate'), ('box.view'),
    ('box.edit'), ('box.delete'), ('finance.view'), ('finance.reconcile'), ('finance.adjust'), ('payout.view'),
    ('payout.approve'), ('commission.view'), ('commission.edit'), ('marketing.view'), ('marketing.campaigns'), ('marketing.broadcast'),
    ('loyalty.view'), ('loyalty.manage'), ('bonus.adjust'), ('content.view'), ('content.edit'), ('analytics.view'),
    ('analytics.reports'), ('dashboard.view'), ('inbox.action'), ('fraud.view'), ('fraud.manage'), ('fraud.configure'),
    ('moderation.view'), ('moderation.edit'), ('review.view'), ('review.edit'), ('review.delete'), ('geo.view'),
    ('geo.edit'), ('geo.pause'), ('catalog.view'), ('catalog.edit'), ('notification.view'), ('notification.edit'),
    ('integration.view'), ('integration.edit'), ('automation.view'), ('automation.manage'), ('audit.view'), ('access.view'),
    ('access.manage')
) AS k(key)
WHERE r.name = 'SUPER_ADMIN' OR (r.name = 'ADMIN' AND k.key <> 'access.manage')
ON CONFLICT DO NOTHING;

INSERT INTO admin_platform.role_permissions (role_id, permission_key)
SELECT r.id, p.key
FROM admin_platform.admin_roles r
JOIN (VALUES
    ('FINANCE_MANAGER', 'dashboard.view'), ('FINANCE_MANAGER', 'payout.view'),
    ('FINANCE_MANAGER', 'commission.view'),

    ('MARKETING_MANAGER', 'dashboard.view'), ('MARKETING_MANAGER', 'marketing.view'),
    ('MARKETING_MANAGER', 'loyalty.view'), ('MARKETING_MANAGER', 'content.view'),

    ('SUPPORT_MANAGER', 'dashboard.view'), ('SUPPORT_MANAGER', 'support.view'),
    ('SUPPORT_MANAGER', 'refund.view'), ('SUPPORT_MANAGER', 'refund.edit'),
    ('SUPPORT_MANAGER', 'user.edit'), ('SUPPORT_MANAGER', 'order.edit'),
    ('SUPPORT_MANAGER', 'review.view')
) AS p(role_name, key) ON p.role_name = r.name
ON CONFLICT DO NOTHING;

--changeset foodsave:adminplatform-permissions-implied-view
-- Ролям, созданным до v2 каталога, добавляем просмотр к уже выданным правам изменения
-- (раньше «просмотр» подразумевался) и сводку — главную страницу админки.
INSERT INTO admin_platform.role_permissions (role_id, permission_key)
SELECT rp.role_id, m.view_key
FROM admin_platform.role_permissions rp
JOIN (VALUES
    ('user.manage', 'user.view'), ('session.terminate', 'user.view'),
    ('partner.edit', 'partner.view'), ('partner.moderate', 'partner.view'),
    ('support.refund', 'refund.view'), ('support.tickets', 'support.view'),
    ('finance.reconcile', 'finance.view'), ('finance.adjust', 'finance.view'),
    ('payout.approve', 'payout.view'), ('commission.edit', 'commission.view'),
    ('marketing.campaigns', 'marketing.view'), ('content.edit', 'content.view'),
    ('loyalty.manage', 'loyalty.view'), ('fraud.manage', 'fraud.view'),
    ('automation.manage', 'automation.view'), ('access.manage', 'access.view')
) AS m(edit_key, view_key) ON m.edit_key = rp.permission_key
ON CONFLICT DO NOTHING;

INSERT INTO admin_platform.role_permissions (role_id, permission_key)
SELECT r.id, 'dashboard.view' FROM admin_platform.admin_roles r
ON CONFLICT DO NOTHING;
