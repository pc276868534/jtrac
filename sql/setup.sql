-- ---------------------------------------------------------------------------
-- JTrac (HUT fork) · 结构化安装脚本（**只有表结构 + 一个模板管理员，不含任何业务数据**）
--
-- 可重复执行（幂等），两种场景都能用：
--   1) 全新库：先启动一次应用让 Hibernate SchemaUpdate 把基础表建出来，再执行本脚本，
--      它会补齐组功能的三张表，并在 users 为空时建一个 admin / change-me-now
--   2) 老库升级：users 里已经有账号，本脚本只补表、加列、加宽字段，**不会插入、修改、删除任何业务行**
--
-- 为什么需要手工执行：SchemaUpdate 只建表、不管已有列（不会把 varchar(100) 改成 500），
-- 且老库 users/spaces 是 MyISAM 时，指向它们的外键会失败并被静默跳过，
-- 结果是「列加上了、表没建出来」，进组页面报 Table 'jtrac.user_groups' doesn't exist。
--
-- 用法：
--   mysql -h<jtrac-mysql> -u<user> -p <db> < sql/setup.sql
-- ---------------------------------------------------------------------------


-- ===========================================================================
-- 一、组功能的结构（jtrac.hbm.xml 里这些关联都声明了 foreign-key="none"，
--     所以这里也不建外键，避免与老库 MyISAM 表冲突）
-- ===========================================================================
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


-- ===========================================================================
-- 一之二、"记住我"登录票据（hut.13）
--     浏览器里只放随机 token，表里只存它的 SHA-256，所以拿走 cookie 不能当口令用，
--     拿走数据库也换不出可用 cookie；改口令/登出即作废该用户全部票据
-- ===========================================================================
create table if not exists remember_me_tokens (
  id bigint(20) not null auto_increment,
  user_id bigint(20) not null,
  token_hash varchar(64) not null,
  created datetime default null,
  expires datetime default null,
  primary key (id),
  unique key uk_rmt_hash (token_hash),
  key idx_rmt_user (user_id)
) engine=InnoDB default charset=utf8;


-- ===========================================================================
-- 二、user_space_roles.group_id（组物化出来的授权行带标记，手工授权恒为 NULL）
--     MySQL 5.x 的 add column 不支持 if not exists，这里查 information_schema 跳过已存在的列
-- ===========================================================================
set @col_exists := (
  select count(*) from information_schema.columns
  where table_schema = database()
    and table_name = 'user_space_roles'
    and column_name = 'group_id'
);
set @ddl := if(@col_exists = 0,
  'alter table user_space_roles add column group_id bigint(20) default null',
  'select ''group_id already exists, skipped'' as note');
prepare stmt from @ddl;
execute stmt;
deallocate prepare stmt;


-- ===========================================================================
-- 三、user_groups.ldap_group_name 加宽到 500（hut.3 起支持多个 LDAP 组名）
--     SchemaUpdate 不会修改已存在的列，重复执行无副作用
-- ===========================================================================
alter table user_groups modify column ldap_group_name varchar(500) default null;


-- ===========================================================================
-- 四、首次部署用的模板管理员（只在 users 表为空时插入；老库有账号时整段自动跳过）
--     口令：本脚本插入的模板账号用 MD5（32 位小写十六进制）。hut.13 起新口令一律存
--     「sha256$盐$哈希」，旧的 MD5 仍可登录，并在该账号第一次登录成功后自动升级
--     建完立刻登录改口令，别把 change-me-now 留在生产
--     全局超级管理员 = user_space_roles 里 space_id 为 NULL 且 role_key='ROLE_ADMIN' 的那一行
--     （空间内管理员则是 space_id 非空 + role_key='ADMIN'）
-- ===========================================================================
insert into users (login_name, name, password, email, locale, locked, prettyDates)
select 'admin', 'Administrator', md5('change-me-now'), 'admin@example.com', 'zh_CN', 0, 0
from dual
where not exists (select 1 from users);

insert into user_space_roles (user_id, space_id, role_key)
select u.id, null, 'ROLE_ADMIN'
from users u
where u.login_name = 'admin'
  and not exists (
    select 1 from user_space_roles r
    where r.user_id = u.id and r.space_id is null and r.role_key = 'ROLE_ADMIN'
  );
