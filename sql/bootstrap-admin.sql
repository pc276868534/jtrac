-- 首次部署：建一个全局超级管理员（模板，务必改口令）
--
-- JTrac 空库启动后会自动建表，但**不会自动建任何账号**，所以没有任何人能登录。
-- 先手工插一行用户 + 一行全局角色（space_id 为 NULL 且 role_key = 'ROLE_ADMIN' 即超级管理员；
-- 空间内的管理员是 space_id 非空 + role_key = 'ADMIN'），再登录。
--
-- 口令：JTrac 用 MD5（Spring Md5PasswordEncoder），32 位小写十六进制，所以 MySQL 的 MD5() 直接可用。
-- 建完请立刻登录改口令，不要把这个默认口令留在生产。
--
-- 用法：
--   mysql -h<jtrac-mysql> -u<user> -p <db> < sql/bootstrap-admin.sql
-- 老库（表由 SchemaUpdate 自动建过）直接执行即可；重复执行前先删掉同名账号。

INSERT INTO users (login_name, name, password, email, locale, locked, prettyDates)
VALUES ('admin', 'Administrator', MD5('change-me-now'), 'admin@example.com', 'zh_CN', 0, 0);

INSERT INTO user_space_roles (user_id, space_id, role_key)
SELECT id, NULL, 'ROLE_ADMIN' FROM users WHERE login_name = 'admin';

-- 想让这个管理员默认看哪几种语言，改上面的 locale 即可（如 zh_CN、en）。
-- 建完用 admin / change-me-now 登录，进「选项 -> 管理用户」立刻改口令，再建空间、建用户组。
