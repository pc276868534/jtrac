# jtrac (HUT fork) — 带"用户组"的企业 Helpdesk

本仓库是 **JTrac 2.3.3 的衍生改造版**，不是原创项目。

- 上游项目：JTrac — "Simple Issue Tracking"，作者 Peter Thomas 等
- 上游地址：https://sourceforge.net/projects/j-trac/ （SVN: `https://svn.code.sf.net/p/j-trac/code/trunk/jtrac/`，本仓库基线为 r1490）
- 许可证：Apache License 2.0（见 `src/license.txt`、`src/notice.txt`，本仓库沿用同一许可证）
- 本仓库改动全部集中在 `info.jtrac` 包内，未引入任何第三方新依赖

## 这个 fork 改了什么

### 1. 新增"用户组"（本仓库的主要目的）

原版 JTrac 只有"用户 ↔ 空间 + 角色"的两级授权（`user_space_roles`），加一个新人要把每个空间的角色手工点一遍。本版本增加"组"这一层：

- 一个组 = 一批成员 + 一批 (空间, 角色) 映射
- 组内成员自动获得该组定义的各空间角色；**新人加进组即继承整组权限，不必逐空间授权**
- 组只做"批量授权"，不动 JTrac 原有授权内核：保存组时把 成员 × (空间,角色) **物化**为普通 `user_space_roles` 行并打上 `group_id` 标记
  - 退出组、删映射时只删带该 `group_id` 标记的行
  - 手工授权（`group_id` 为 NULL）永远不受组影响
  - 用户手上已有的同 (空间,角色) 不会重复插入
- 组表结构：`user_groups`、`group_members`、`group_space_roles`，以及 `user_space_roles` 新增可空列 `group_id`；全新库由 JTrac 自带的 `SchemaUpdate` 启动时增量创建，**老库（`users`/`spaces` 为 MyISAM）请先执行 `sql/group-tables-migration.sql`**，原因见下文"数据库说明"
- 界面入口：`选项` → `管理用户组`（仅超级管理员可见），列表/新建/编辑/删除，风格与原版管理页一致

界面上的每个"添加成员 / 添加空间角色 / 移除"都是**即时落库并重载页面**，不存在"改了没保存就丢"的状态。

组页面等价于"发权限"（一个组就是一批空间+角色），所以入口不仅靠菜单隐藏，而是三层拦截：页面构造函数、`JtracApplication` 的页面实例化授权、`JtracImpl` 的服务层校验，非超级管理员一律打回。新增组相关页面时记得同步加进 `JtracApplication.requiresSuperUser()`。

### 2. LDAP 预留

`user_groups.ldap_group_name` 字段已预留（表单里可填"LDAP 组"），用于将来把组成员交给 LDAP 目录同步。**当前版本没有实现 LDAP 运行时同步**：`jtrac.properties` 里 `ldap.*` 未启用时，成员仍在页面手工维护；启用 LDAP 后需要再加一个同步任务，把目录组成员写进 `group_members`。

### 3. 运维向的小改造（与本仓库同批）

- 移除内置 Wiki 与 Rest servlet（`WEB-INF/web.xml`），顶部 "WIKI" 链接改指外部 DokuWiki（`/dokuwiki/`），文案 key `header.wiki` 在各语言包里改成 `DOKUWIKI`
- `session-config` / `cookie-config` 增加 `http-only`，避免脚本读取会话 Cookie

## 目录结构

```
src/                  JTrac 2.3.3 源码（含本 fork 的全部改动）
  src/main/java/info/jtrac/domain/UserGroup.java        新增：组
  src/main/java/info/jtrac/domain/GroupSpaceRole.java   新增：组的 (空间,角色) 映射
  src/main/java/info/jtrac/domain/UserSpaceRole.java    改：加 group 关联与 isFromGroup()
  src/main/java/info/jtrac/wicket/GroupListPage.*       新增：组列表
  src/main/java/info/jtrac/wicket/GroupFormPage.*       新增：组编辑
  src/main/java/info/jtrac/wicket/OptionsPage.*         改：挂 "管理用户组" 入口
  src/main/resources/jtrac.hbm.xml                      改：三张新表 + user_space_roles.group_id
  src/main/resources/messages*.properties               改：组相关文案 + header.wiki
build-groups-war.ps1  构建脚本：拿官方 2.3.3 war 当基准，替换 classes 后重新打包
sql/group-tables-migration.sql  老库（MyISAM）升级时补建组表用的结构脚本（无数据）
```

## 构建

前置：JDK 8+（实测 JDK 26 用 `--release 8` 也可）、PowerShell 7、一份**官方 2.3.3 war** 作为基准包（里面带着 54 个运行期 jar）。

```powershell
pwsh -File .\build-groups-war.ps1 `
  -BaseWar  "D:\path\to\jtrac.war" `
  -Version  "2.3.3-hut.1" `
  -WorkDir  "C:\jtrac-build\work" `
  -OutWar   "C:\jtrac-build\jtrac-groups-2.3.3-hut.1.war"
```

脚本做四件事：编译 `src` 全量 Java（classpath 取自基准 war 的 `WEB-INF/lib`，另加 `javax.servlet-api-3.1.0.jar`，属 provided 依赖、war 里没有）；拷贝页面模板与静态资源；从基准 war 补回源码树里没有的单个 class（`DiffMatchPatch$1`）；生成 `jtrac-version.properties` 并重新打包。

`extra/javax.servlet-api-3.1.0.jar` 不入库（见 `.gitignore`），请自行从 Maven Central 取 `javax.servlet:javax.servlet-api:3.1.0`。

## 数据库说明

**本仓库不包含任何数据库内容**：没有 SQL dump、没有建库脚本、没有账号口令。

JTrac 自带 `SchemaUpdate`，war 启动时会自动把缺失的表/列建出来。**全新库没问题；老库要留意下面这个坑**。

### 老库（MyISAM）升级的坑 —— hut.2 修复

`users`、`spaces` 在原始 JTrac 里是 MyISAM。Hibernate 给新表建外键时，凡是指向这两张表的外键都会失败（MyISAM 不支持外键），`SchemaUpdate` 只打印失败语句、不中断启动，结果就是"列加上了、表没建出来"，进组页面报 `Table 'jtrac.user_groups' doesn't exist`。

hut.2 的处理：`jtrac.hbm.xml` 里所有涉及组的新关联一律声明 `foreign-key="none"`，让建表不依赖老库的表引擎；已经在跑的老库若已处于"列有、表无"的半状态，直接执行一次：

```
mysql -h<jtrac-mysql> -u<用户> -p <库名> < sql/group-tables-migration.sql
```

脚本是幂等的（`create table if not exists`），只建结构、不碰数据；`user_space_roles.group_id` 那句若该列已存在请跳过。

日志里若出现一次 `Duplicate column name 'group_id'` 的 ERROR 属正常，说明列已存在。

## 已知限制

- 组只在 `user_space_roles` 层面授权，不改变 JTrac 的 `ROLE_ADMIN` / 空间角色判定逻辑
- 组删除会连带删除该组物化出来的授权行；手工授权的行保留
- 组成员变动即时生效，用户下次登录/刷新页面后看到的空间列表随之变化（JTrac 每次请求都按库判定权限）

## 版本记录

只列表结构或行为上的变化，方便对照回滚。

| tag | 内容 |
|---|---|
| `2.3.3-hut.1` | 组功能初版：三张新表 + 物化授权 + 组列表/组表单 |
| `2.3.3-hut.2` | 老库升级修复：组相关关联全部 `foreign-key="none"`，`sql/group-tables-migration.sql` |
| `2.3.3-hut.3` | 组成员页显示"（来自组 X）"、组继承行禁止单独删除；用户页新增"所属用户组"（一人可进多组）；LDAP 组名字段支持多值 |
| `2.3.3-hut.4` | 组写入改 HQL 批量删除（修 `ObjectDeletedException`）；同步改"两遍扫"，删后能再加回 |
| `2.3.3-hut.5` | 写方法改名 `store*` 以落进写事务（修 `read-only mode`）；"管理用户组"菜单移到"管理用户"下方 |
| `2.3.3-hut.6` | 修组内"移除空间/角色"的 `StaleStateException`（只移集合，交给孤儿删除）；新建组 id 回写；超管三层守卫；多组交叉同角色不丢权；移除授权按 id 身份删；`sync*` 进写事务；LDAP 列宽 500 补迁移；组名长度与重名提示 |

### 几个踩过的 Hibernate 坑（改代码前先看）

1. **删子对象不要用 HQL 批量删**：`User.spaceRoles` / `UserGroup.spaceRoles` 都是 `cascade=all` / `all-delete-orphan`，批量删了行再从集合里移出，flush 时会再删一次 → `Batch update returned unexpected row count from update [0]`。正确做法是只动集合，交给孤儿删除。
2. **`merge()` 不回写 id**：新建对象 `merge` 后原实例 id 仍是 0，要用返回值。
3. **事务白名单靠方法名前缀**：`applicationContext.xml` 只让 `store*/update*/remove*/bulkUpdate*/sync*` 开写，其余只读。新写方法必须叫这些名字，否则 `Write operations are not allowed in read-only mode`。
4. **`merge` 之后要 `flush`**：否则紧随的同步查询读到入库前的快照，会出现"刚加完第二个成员，查出来只有 1 个"。

## 许可与致谢

代码来自 JTrac 2.3.3（Apache License 2.0），本仓库仅为内部改造的公开留档。原始版权声明保留在 `src/license.txt` 与各源文件头部。
