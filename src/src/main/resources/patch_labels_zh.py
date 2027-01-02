# -*- coding: utf-8 -*-
import io

lines = [
 u"config.ldap.url = LDAP 服务器地址，如 ldap://192.168.1.4:389（留空则用 jtrac.properties 里的值）",
 u"config.ldap.searchBase = 用户搜索基准 DN，如 cn=users,dc=nas,dc=local（留空则用 jtrac.properties 里的值）",
 u"config.ldap.activeDirectoryDomain = Active Directory 域名，Synology 目录服务器这类标准 LDAP 留空",
 u"config.ldap.searchKey = 用于匹配登录名的属性（默认 uid，Active Directory 用 sAMAccountName）",
 u"config.ldap.nameAttributes = 用于取用户姓名的属性，逗号分隔，取第一个非空值（默认 gecos,displayName,cn）",
 u"config.ldap.mailKey = 用于取邮箱地址的属性（默认 mail）",
]
block = "\n".join(lines) + "\n"
escaped = block.encode("ascii", "backslashreplace").decode("ascii")
name = "messages_zh_CN.properties"
with io.open(name, "r", encoding="latin-1") as f:
    content = f.read()
if "config.ldap.nameAttributes" in content:
    print("already patched, skip")
else:
    if not content.endswith("\n"):
        content += "\n"
    content += escaped
    with io.open(name, "w", encoding="latin-1") as f:
        f.write(content)
    print("patched", name)
