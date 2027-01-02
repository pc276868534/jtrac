# -*- coding: utf-8 -*-
import io

en = """
config.ldap.url = LDAP server url, e.g. ldap://192.168.1.4:389 (empty = value from jtrac.properties)
config.ldap.searchBase = Base DN used to look up users, e.g. cn=users,dc=nas,dc=local (empty = value from jtrac.properties)
config.ldap.activeDirectoryDomain = Active Directory domain, leave empty for a standard LDAP server such as Synology Directory Server
config.ldap.searchKey = Attribute used to match the login name (default uid, sAMAccountName for Active Directory)
config.ldap.nameAttributes = Attributes used for the user name, comma separated, first non empty wins (default gecos,displayName,cn)
config.ldap.mailKey = Attribute used for the email address of the user (default mail)
"""

zh = """
config.ldap.url = LDAP \u670d\u52a1\u5668\u5730\u5740\uff0c\u5982 ldap://192.168.1.4:389\uff08\u7559\u7a7a\u5219\u7528 jtrac.properties \u91cc\u7684\u503c\uff09
config.ldap.searchBase = \u7528\u6237\u641c\u7d22\u57fa\u51c6 DN\uff0c\u5982 cn=users,dc=nas,dc=local\uff08\u7559\u7a7a\u5219\u7528 jtrac.properties \u91cc\u7684\u503c\uff09
config.ldap.activeDirectoryDomain = Active Directory \u57df\u540d\uff0c\u1f00Synology \u76ee\u5f55\u670d\u52a1\u5668\u8fd9\u7c7b\u6807\u51c6 LDAP \u7559\u7a7a
config.ldap.searchKey = \u7528\u4e8e\u5339\u914d\u767b\u5f55\u540d\u7684\u5c5e\u6027\uff08\u9ed8\u8ba4 uid\uff0cActive Directory \u7528 sAMAccountName\uff09
config.ldap.nameAttributes = \u7528\u4e8e\u53d6\u7528\u6237\u59d3\u540d\u7684\u5c5e\u6027\uff0c\u9017\u53f7\u5206\u9694\uff0c\u53d6\u7b2c\u4e00\u4e2a\u975e\u7a7a\u503c\uff08\u9ed8\u8ba4 gecos,displayName,cn\uff09
config.ldap.mailKey = \u7528\u4e8e\u53d6\u90ae\u7bb1\u5730\u5740\u7684\u5c5e\u6027\uff08\u9ed8\u8ba4 mail\uff09
"""
zh = zh.replace("\\u1f00", "\\u5bf9")

for name, block in (("messages.properties", en), ("messages_en.properties", en), ("messages_zh_CN.properties", zh)):
    with io.open(name, "r", encoding="iso-8859-1") as f:
        content = f.read()
    if "config.ldap.nameAttributes" in content:
        print("skip", name); continue
    if not content.endswith("\n"):
        content += "\n"
    content += block.lstrip("\n")
    with io.open(name, "w", encoding="iso-8859-1") as f:
        f.write(content)
    print("patched", name)
