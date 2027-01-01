-- ---------------------------------------------------------------------------
-- JTrac 用户组功能 · 老库升级用建表脚本（仅结构，不含任何数据）
--
-- 什么时候需要手工执行？
--   全新安装：不用。应用启动时 Hibernate SchemaUpdate 会自动建表。
--   老库升级（例如由 2.3.3 原始库升级上来、users/spaces 仍是 MyISAM）：
--     SchemaUpdate 在给这三张表加外键时可能失败并静默跳过，导致组功能报
--     "Table 'jtrac.user_groups' doesn't exist"。此时执行本脚本补齐即可。
--
-- 说明：三张表统一用 InnoDB、不建任何外键约束，与 jtrac.hbm.xml 中
--       foreign-key="none" 的声明一致，避免与老库的 MyISAM 表冲突。
-- 执行方式（示例）：
--   mysql -h<jtrac-mysql> -u<用户> -p <库名> < group-tables-migration.sql
-- ---------------------------------------------------------------------------

create table if not exists user_groups (
  id bigint(20) not null auto_increment,
  version int(11) not null default 0,
  name varchar(50) not null,
  description text,
  ldap_group_name varchar(500) default null,
  is_active bit(1) not null default b'1',
  primary key (id),
  unique key uk_user_groups_name (name)
) engine=InnoDB default charset=utf8;

create table if not exists group_members (
  group_id bigint(20) not null,
  user_id bigint(20) not null,
  primary key (group_id, user_id),
  key idx_group_members_user (user_id)
) engine=InnoDB default charset=utf8;

create table if not exists group_space_roles (
  id bigint(20) not null auto_increment,
  group_id bigint(20) not null,
  space_id bigint(20) not null,
  role_key varchar(50) not null,
  primary key (id),
  key idx_gsr_group (group_id),
  key idx_gsr_space (space_id)
) engine=InnoDB default charset=utf8;

-- 由组功能物化出来的 user_space_roles 行带 group_id 标记（手工授权恒为 NULL）
-- 注：MySQL 5.x 的 add column 不支持 if not exists；若该列已存在请跳过这一行。
alter table user_space_roles add column group_id bigint(20) default null;

-- ---------------------------------------------------------------------------
-- 已经建过表的老库，还要加宽 ldap_group_name 才能存多个 LDAP 组名
-- （Hibernate SchemaUpdate 只会建表，不会把已有列 100 改成 500）
-- 重复执行无副作用。
-- ---------------------------------------------------------------------------
alter table user_groups modify column ldap_group_name varchar(500) default null;
