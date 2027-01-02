# jtrac (HUT fork) — 带「用户组」与 LDAP 同步的 JTrac 2.3.3

> **来源声明**：本仓库是 **JTrac 2.3.3 的衍生改造版**，不是原创项目，也不代表上游立场。
> 原始项目为 JTrac — *Simple Issue Tracking*，作者 Peter Thomas 等，主页 <https://sourceforge.net/projects/j-trac/>，
> 基线为 SVN trunk r1490，许可证 Apache License 2.0（原文保留在 `src/license.txt`、`src/notice.txt`）。
> 本仓库的全部改动集中在 `info.jtrac` 包内，见 `NOTICE`。
> 如果你是来找原版 JTrac，请去上游站点；这里的代码只适合「想要用户组 + 目录账号打通」的场景。

现成可部署的包：仓库根目录的 **`jtrac-groups-2.3.3-hut.14.war`**，丢进容器即可跑，无需编译。

---

## 一、这个 fork 增加的三个能力

### 1. 用户组（组 = 一批成员 + 一批「空间 + 角色」）

原版 JTrac 只有「用户 ↔ 空间 + 角色」两级授权（表 `user_space_roles`），来一个新人要把每个空间的角色手工点一遍。
本版加一层「组」：

- 一个组 = 一批成员 + 一批 `(空间, 角色)` 映射；**把人拉进组就继承整组权限**
- 不动 JTrac 原有授权内核：保存组时把 `成员 × (空间,角色)` **物化**成普通 `user_space_roles` 行，并打上 `group_id` 标记
- 退出组 / 删映射只删带该 `group_id` 标记的行；手工授权的行（`group_id` 为 NULL）永远不受影响
- 用户手上已有同一 `(空间,角色)` 时不重复插入；一个用户可同时在多个组
- 新表 `user_groups`、`group_members`、`group_space_roles`，外加 `user_space_roles.group_id` 可空列
- 界面入口：`选项 → 管理用户组`（超级管理员可见），权限三层拦截（页面构造 / Wicket 页面实例化 / 服务层）

### 2. LDAP：登录即同步姓名与邮箱（bugzero 风格）

JTrac 原本「LDAP 只管验密码」，姓名邮箱全来自本地 `users` 表——目录里改了名，JTrac 里不会变。本版补上同步：

- 绑定成功后，把目录条目的**姓名**与**邮箱**写回本地 `users` 行（`update User set ...`，只写有差异的字段）
- 姓名取值顺序可配，默认 `gecos → displayName → cn`（第一个非空的赢）；邮箱默认取 `mail`
- 目录属性为空时**不覆盖**本地已有值，避免把手工维护的资料清空
- 同步失败只记 WARN，绝不阻塞登录；口令、空间角色、个人偏好一律不碰
- 已实测：目录里改 `gecos`/`mail` → 下一次登录 JTrac 里就变（`users.name` / `users.email`）

### 3. 连接参数与属性映射可以在页面上改，改完下一次登录生效

- `选项 → 配置链接` 新增 6 个键（下表），值存 `config` 表；留空则回落到 `jtrac.properties`
- 每次登录前重新读一次配置，**不需要重启容器**
- 「是否启用 LDAP」仍由 `jtrac.properties` 里 `ldap.url` 是否为空决定（启动期判定），页面上的 `ldap.url` 只决定「连哪里」

| 配置键 | 含义 | 留空时的行为 |
| --- | --- | --- |
| `ldap.url` | 目录地址，如 `ldap://ldap.example.com:389` | 用 `jtrac.properties` |
| `ldap.searchBase` | 用户搜索基准 DN，如 `cn=users,dc=example,dc=com` | 用 `jtrac.properties` |
| `ldap.activeDirectoryDomain` | Active Directory 域名；标准 LDAP（OpenLDAP、Synology Directory Server 等）留空 | 用 `jtrac.properties` |
| `ldap.searchKey` | 用于匹配登录名的属性 | `uid`（AD 下为 `sAMAccountName`） |
| `ldap.nameAttributes` | 姓名属性优先级，逗号分隔 | `gecos,displayName,cn` |
| `ldap.mailKey` | 邮箱属性 | `mail` |

### 4. 运维向小改造

- 移除内置 Wiki 与 Rest servlet；顶部 `WIKI` 链接指向外部 DokuWiki（`/dokuwiki/`），文案 key `header.wiki`
- 会话 Cookie 增加 `http-only`

---

## 二、直接部署（不用编译）

### 方式 A：docker compose（推荐，两条命令起来）

```
deploy/
  docker-compose.yml          # Jetty 9.4 + MySQL 5.7
  jtrac.properties.example    # 配置模板，复制成 jtrac.properties 再改
```

```bash
cd deploy
cp jtrac.properties.example jtrac.properties
# 编辑 jtrac.properties：数据库账号口令、ldap.*（不启用 LDAP 就把 ldap.url 留空）
docker compose up -d
```

4. 建第一个管理员（空库 JTrac 会建表，但**不会建任何账号**，没人能登录）：

```bash
mysql -h127.0.0.1 -P3306 -ujtrac -p jtrac < ../sql/setup.sql
```

登录 `admin` / `change-me-now`，立刻改口令。
5. 打开 `http://<主机>:8080/jtrac/app`。

**需要自行放一个 MySQL JDBC 驱动**：把 `mysql-connector-java-5.1.49.jar` 放到 `deploy/lib/`（compose 会把它挂进容器的 `lib/ext`）。
- 5.1.x 对应 `com.mysql.jdbc.Driver`（本仓库自带配置用的就是它）
- 想用 MySQL 8 驱动也行，把 `database.driver` 改成 `com.mysql.cj.jdbc.Driver`
- 驱动不随仓库分发（许可证与上游不同），从 <https://downloads.mysql.com/archives/community/> 或 Maven Central `mysql:mysql-connector-java:5.1.49` 取

### 方式 B：官方 war 丢进现成容器

1. 准备一个支持 **Servlet 3.1（javax.servlet）** 的容器：Jetty 9.4.x、Tomcat 8.5/9（**不要**用 Tomcat 10+，那是 jakarta 包名，这个 war 会 404）
2. 把 `jtrac-groups-2.3.3-hut.14.war` 改名为 `jtrac.war` 放进 `webapps/`
3. 把 MySQL 驱动放进容器的公共 lib（Jetty `lib/ext`、Tomcat `lib/`）
4. 准备 `jtrac.home`：给它一个目录，里面放 `jtrac.properties`；用 `-Djtrac.home=/path/to/home` 启动，或在 `WEB-INF/classes/jtrac-init.properties` 里写 `jtrac.home=...`，或在 `web.xml` 加同名 init-param
5. 建库与账号（MySQL 5.7 / MariaDB 10.x 均可）：

```sql
CREATE DATABASE jtrac DEFAULT CHARACTER SET utf8mb4;
CREATE USER 'jtrac'@'%' IDENTIFIED BY 'change-me';
GRANT ALL PRIVILEGES ON jtrac.* TO 'jtrac'@'%';
```

6. 启动容器。JTrac 自带 `SchemaUpdate`，**空库会自动建全部表**，不需要手工导入任何 DDL
7. 跑一次 `sql/setup.sql`（补齐组功能结构（含 `remember_me_tokens` 票据表），并在 users 为空时建第一个管理员）：`mysql ... jtrac < sql/setup.sql`，然后 `admin` / `change-me-now` 登录并立即改口令。JTrac 用 MD5 存口令（32 位小写十六进制），所以 `MD5()` 直接可用；全局超级管理员 = `user_space_roles` 里 `space_id` 为 NULL 且 `role_key='ROLE_ADMIN'` 的那一行，空间内管理员则是 `space_id` 非空 + `role_key='ADMIN'`

### `jtrac.properties` 最小示例

```properties
database.driver=com.mysql.jdbc.Driver
database.url=jdbc:mysql://db:3306/jtrac?useUnicode=true&characterEncoding=UTF-8&zeroDateTimeBehavior=convertToNull
database.username=jtrac
database.password=change-me
hibernate.dialect=org.hibernate.dialect.MySQL5InnoDBDialect
hibernate.show_sql=false

# 不启用 LDAP 就留空；启用后必须重启一次容器（启动期判定）
ldap.url=
ldap.searchBase=
ldap.activeDirectoryDomain=
```

启用 LDAP 后，其余连接参数与属性映射可以去 `选项 → 配置链接` 里改，改完下一次登录生效。

---

## 三、从源码构建

两条路，任选。

### 路线 1：脚本式（本仓库的产线，最稳）

前置：JDK 8+（实测 JDK 26 加 `--release 8` 也能过）、PowerShell 7、一份**官方 JTrac 2.3.3 war** 作为 classpath 基准（里面有 54 个运行期 jar）、`javax.servlet-api-3.1.0.jar`（provided 依赖，war 里没有）。

```powershell
pwsh -File .\build-groups-war.ps1 `
  -BaseWar  "D:\path\to\jtrac.war" `
  -Version  "2.3.3-hut.14" `
  -WorkDir  "C:\jtrac-build\work" `
  -OutWar   "C:\jtrac-build\jtrac-groups-2.3.3-hut.14.war"
```

脚本做四件事：解包基准 war → 用它 `WEB-INF/lib` 当 classpath 全量编译 `src`（`javac --release 8`）→ 拷贝模板与静态资源、补回源码树里缺的单个 class（`DiffMatchPatch$1`）→ 写 `jtrac-version.properties` 后重新打包。
`.gitignore` 排除了 `extra/*.jar`，servlet-api 请自行从 Maven Central 取。

**构建别放在网络盘上**：javac 往 SMB 写 class 会慢到不可用，`-WorkDir` 指本地盘。

### 路线 2：Maven

`src/pom.xml` 是上游 2.3.3 的 pom（wicket 1.3.7 / spring 2.5.6 / hibernate 3.2.7 那一套），依赖都在 Maven Central：

```bash
cd src && mvn -DskipTests package
```

产物 `src/target/jtrac-2.3.3.war` 只包含**本仓库源码**，运行期库靠 Maven 解析；若要「一个 war 自包含」，用路线 1。
上游那套老依赖在 JDK 11+ 上没验证过，稳妥用 JDK 8 构建。

---

## 四、LDAP 怎么接（踩过的坑）

- **绑定 DN 直接拼**：非 AD 模式下用 `searchKey + "=" + 登录名 + "," + searchBase` 去 bind，所以**用户条目必须直接位于 `searchBase` 下一层**（如 `uid=alice,cn=users,dc=example,dc=com`）。不做「先查真实 DN 再 bind」的兜底，这是已知限制
- **AD 模式**：`ldap.activeDirectoryDomain` 非空即走 `DOMAIN\user` + FastBind 控制，`searchKey` 默认换 `sAMAccountName`
- **只读同步，不写目录**：本版只从目录读姓名/邮箱，从不往目录写。想在目录侧改口令、加用户，走你目录自己的工具
- **全新用户不会自动建号**：目录里有、JTrac 库里没有的人，首次登录仍会失败（`ldap user not allocated to any Spaces`）。先在 `管理用户` 里建同名账号或用 LDAP 组映射，autoprovision 还没做
- **同一次登录页头还是旧名**：姓名同步是 bulk HQL 写的，绕过 Hibernate 一级缓存，页头下次登录才刷新——属预期行为
- Synology Directory Server 实测要点：用户容器的常见 DN 是 `cn=users,...`（不是 `ou=people,...`）；绑定账号用目录里的管理员条目（`uid=admin,cn=users,...`），不是 DSM 的 `admin`

---

## 五、数据库

**本仓库不含任何业务数据**：没有 dump、没有数据行、没有口令。`sql/setup.sql` 只有表结构 + 一个 `change-me-now` 的模板管理员（且仅在 users 表为空时才插入）。

JTrac 的 `SchemaUpdate` 启动时会增量建表，**空库直接可用**。老库要留意这个坑：

`users`、`spaces` 在原始 JTrac 里是 MyISAM，Hibernate 给新表建外键时，凡指向这两张表的外键都会失败（MyISAM 不支持外键），`SchemaUpdate` 只打日志不中断，结果「列加上了、表没建出来」，进组页面报 `Table 'jtrac.user_groups' doesn't exist`。

hut.2 的修法：`jtrac.hbm.xml` 里所有涉及组的新关联一律 `foreign-key="none"`。已在跑的老库若处于「列有、表无」的半状态，执行一次：

```bash
mysql -h<jtrac-mysql> -u<user> -p <db> < sql/setup.sql
```

脚本幂等（`create table if not exists`），只建结构不碰数据；`user_space_roles.group_id` 那句若列已存在，日志里出现一次 `Duplicate column name 'group_id'` 属正常。

---

## 六、目录结构

```
src/                                JTrac 2.3.3 源码（含本 fork 全部改动）
  src/main/java/info/jtrac/domain/UserGroup.java            新增：组
  src/main/java/info/jtrac/domain/GroupSpaceRole.java       新增：组的 (空间,角色)
  src/main/java/info/jtrac/domain/UserSpaceRole.java        改：group 关联 + isFromGroup()
  src/main/java/info/jtrac/wicket/GroupListPage.*           新增：组列表
  src/main/java/info/jtrac/wicket/GroupFormPage.*           新增：组编辑
  src/main/java/info/jtrac/acegi/JtracLdapAuthenticationProvider.java  改：登录后同步姓名/邮箱、运行时可配
  src/main/java/info/jtrac/domain/Config.java               改：ldap.* 进入配置白名单
  src/main/java/info/jtrac/hibernate/HibernateJtracDao.java 改：updateUserProfileFromLdap()
  src/main/resources/jtrac.hbm.xml                          改：三张新表 + user_space_roles.group_id
  src/main/resources/messages*.properties                   改：组与 LDAP 文案
build-groups-war.ps1                构建脚本（基准 war + 重打包）
sql/setup.sql                       唯一的安装脚本：建组功能结构 + 首次部署建模板管理员，幂等、无业务数据
jtrac-groups-2.3.3-hut.14.war       现成可部署包
deploy/                             docker compose 与配置模板
```

---

## 七、版本记录

| tag | 内容 |
| --- | --- |
| `2.3.3-hut.1` | 组功能初版：三张新表 + 物化授权 + 组列表/组表单 |
| `2.3.3-hut.2` | 老库升级修复：组相关关联全部 `foreign-key="none"`，配套结构脚本（现已并入 `sql/setup.sql`） |
| `2.3.3-hut.3` | 组成员页显示「（来自组 X）」、组继承行禁止单独删除；用户页新增「所属用户组」；LDAP 组名支持多值 |
| `2.3.3-hut.4` | 组写入改 HQL 批量删（修 `ObjectDeletedException`）；同步改「两遍扫」 |
| `2.3.3-hut.5` | 写方法改名 `store*` 以落进写事务（修 `read-only mode`）；「管理用户组」菜单移到「管理用户」下方 |
| `2.3.3-hut.6` | 修「移除空间/角色」`StaleStateException`；超管三层守卫；多组交叉同角色不丢权；按 id 身份删授权 |
| `2.3.3-hut.7` | 组表单三个输入框等宽；组名长度与重名提示 |
| `2.3.3-hut.8` | LDAP 登录后把目录里的姓名/邮箱同步进本地 `users` 行（只写差异、空值不清空） |
| `2.3.3-hut.9` | 姓名取值链 `gecos → displayName → cn`；6 个 `ldap.*` 键进配置页，运行时生效、免重启 |
| `2.3.3-hut.10` | 修复语言包被截断导致界面回落英文（zh_CN 原文逐字节还原） |
| `2.3.3-hut.11` | 文档与交付整理：README 部署指南、docker compose、配置模板、示例地址脱敏；war 入仓 |
| `2.3.3-hut.12` | 安装脚本合并为单个 `sql/setup.sql`（结构 + 模板管理员，幂等）；代码注释与文档里的内部空间名/账号示例全部脱敏 |
| `2.3.3-hut.14` | 越权拦截体验修复：被拦下的请求以前因 `ErrorPage` 缺无参构造，直接渲染成 Wicket 500 异常堆栈，现在正常显示“抱歉，你无权打开该页面”；同时复验“空间管理员”二级守卫（空间层管理员角色键是 `ROLE_ADMIN`，`ADMIN`/`GUEST` 是各空间自定义的工作流角色，不等于空间管理员） |
| `2.3.3-hut.13` | 安全审计修复：记住我改为服务端随机票据（只存 SHA-256，单次使用 + 登录轮换，登出/改口令即作废）、口令由无盐 MD5 升级为加盐 SHA-256（旧哈希仍可登录，首次登录成功后自动改写）、登录后更换 session id、管理页与写操作加超管/空间管理员校验、Excel 导入页恢复 HTML 转义、附件下载文件名 CR/LF 净化且内联渲染仅限栅格图与纯文本、LDAP 登录名白名单 + 过滤器转义 + 单次登录配置改为不可变快照（并发串味修复）、同步姓名/邮箱按列宽截断、删除空间/用户时清理组关联行、普通成员移除组的参数顺序修正、构建脚本增加语言包闸门 |

### 几个踩过的 Hibernate 坑（改代码前先看）

1. **删子对象别用 HQL 批量删**：`User.spaceRoles` / `UserGroup.spaceRoles` 都是 `cascade=all` / `all-delete-orphan`，批量删了行再从集合里移出，flush 时会再删一次 → `Batch update returned unexpected row count from update [0]`。只动集合，交给孤儿删除
2. **`merge()` 不回写 id**：新建对象 merge 后原实例 id 仍是 0，要用返回值
3. **事务白名单靠方法名前缀**：`applicationContext.xml` 只让 `store*/update*/remove*/bulkUpdate*/sync*` 开写事务，其余只读；新写方法必须叫这些名字，否则 `Write operations are not allowed in read-only mode`
4. **`merge` 之后要 `flush`**：否则紧随的同步查询读到入库前的快照，出现「刚加完第二个成员，查出来只有 1 个」

---

## 八、已知限制

- 组只在 `user_space_roles` 层面授权，不改 JTrac 的 `ROLE_ADMIN` 与空间角色判定逻辑
- 删组会连带删该组物化出来的授权行；手工授权的行保留
- 多组同时授予同一 `(空间,角色)` 会留下重复的 `user_space_roles` 行（不影响权限判定，未加唯一索引）
- LDAP 只有登录时同步，没有定时任务；目录里删人不会自动停用 JTrac 账号
- 没有 autoprovision（首次登录自动建号）、没有 LDAP 组 → JTrac 用户组的自动映射（`user_groups.ldap_group_name` 目前只是预留字段）
- `messages_zh_CN.properties` 比英文包少约 100 个键（上游 2.3.3 自带状态），这些位置回落英文
- 站点默认语言取 `config.locale.default`，未设置时回落 `en`（登录后按用户自己的语言设置）

## 九、许可与致谢

- 代码源自 JTrac 2.3.3，**Apache License 2.0**，原始版权声明保留在 `src/license.txt`、`src/notice.txt` 与各源文件头
- 本仓库为个人改造留档，允许公开参考与引用，**请保留来源声明**并注明「基于 JTrac 2.3.3（HUT fork）」
- 运行期 jar 沿用基准 2.3.3 war 内的版本（其中部分库比上游 2.3.3 新，如 POI 5.2.5、HikariCP 4.0.3、commonmark 0.22.0），各自遵循其原始许可证
- MySQL Connector/J 不随仓库分发


