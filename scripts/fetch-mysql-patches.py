#!/usr/bin/env python3
"""Fetch only pinned public Oracle OL9 RPMs; optionally use the authenticated local archive."""
import hashlib
from pathlib import Path
import urllib.request, urllib.parse, sys, os
root=Path(__file__).resolve().parents[1]/"patches/mysql"
hosts={"yum.oracle.com","free.linux.oracle.com"}
class SafeRedirect(urllib.request.HTTPRedirectHandler):
    def redirect_request(self, req, fp, code, msg, headers, newurl):
        u=urllib.parse.urlsplit(newurl)
        if u.scheme!="https" or u.hostname not in hosts or u.username or u.password or u.port not in (None,443):
            raise ValueError("Unapproved vendor download redirect")
        return super().redirect_request(req,fp,code,msg,headers,newurl)
opener=urllib.request.build_opener(SafeRedirect)
for target,arch in (("arm64","aarch64"),("amd64","x86_64")):
    folder=root/target
    expected={f"sqlite-libs-3.34.1-13.el9_9.{arch}.rpm",f"shadow-utils-4.9-17.el9_9.1.{arch}.rpm"}
    pins={}
    for line in (folder/"ORACLE-PINS.sha256").read_text().splitlines():
        checksum,name=line.split()
        if name in pins or len(checksum)!=64:raise ValueError("Invalid manifest")
        pins[name]=checksum
    if set(pins)!=expected:raise ValueError("Unexpected manifest")
    for name,digest in pins.items():
        p=folder/name
        def valid(data):return len(data)<=5_000_000 and hashlib.sha256(data).hexdigest()==digest
        if p.is_file() and not p.is_symlink() and valid(p.read_bytes()): continue
        for host in sorted(hosts):
            url=f"https://{host}/repo/OracleLinux/OL9/baseos/latest/{arch}/getPackage/{name}"
            try:
                with opener.open(url,timeout=30) as response:data=response.read(5_000_001)
                if not valid(data): raise ValueError("Vendor package does not match reviewed hash")
                tmp=p.with_suffix(".partial");tmp.write_bytes(data);os.replace(tmp,p);break
            except Exception as e:
                last=e
        else:raise SystemExit(f"Pinned RPM unavailable: {name}; supply exact reviewed RPM instead")
        print(f"Verified download {name}")
