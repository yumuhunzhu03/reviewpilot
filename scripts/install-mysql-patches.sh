#!/bin/sh
# Accept exactly reviewed vendor package identities and trusted signatures.
set -eu
export LC_ALL=C
arch="$1"
case "$arch" in arm64) pkgarch=aarch64;; amd64) pkgarch=x86_64;; *) exit 1;; esac
cd "$2"
sqlite="sqlite-libs-3.34.1-13.el9_9.$pkgarch.rpm"
shadow="shadow-utils-4.9-17.el9_9.1.$pkgarch.rpm"
test -f "$sqlite" && test -f "$shadow" && test -f ORACLE-PINS.sha256
set -- ./*.rpm
test "$#" -eq 2
awk -v a="$sqlite" -v b="$shadow" 'NF!=2{bad=1}$2==a{aa++}$2==b{bb++}END{exit(bad||NR!=2||aa!=1||bb!=1)}' ORACLE-PINS.sha256
sha256sum --strict -c ORACLE-PINS.sha256
for file in "$sqlite" "$shadow"; do
  sig=$(rpmkeys --checksig --verbose "$file")
  printf '%s\n' "$sig" | grep -Eiq 'signature.*: OK[[:space:]]*$'
  if printf '%s\n' "$sig" | grep -Eiq 'NOT OK|NOKEY|UNTRUSTED|BAD signature'; then exit 1; fi
  test "$(rpm -qp --qf '%{NAME}-%{VERSION}-%{RELEASE}.%{ARCH}' "$file")" = "${file%.rpm}"
done
rpm -Uvh "$sqlite" "$shadow"
rpm -q "${sqlite%.rpm}" "${shadow%.rpm}"
