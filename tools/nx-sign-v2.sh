#!/bin/bash
# nx-sign-v2.sh <package-dir> <private.pem>
# Writes <package-dir>/signature-v2.bin: SHA256withRSA over "NXSIG2\n"
# then one "name length sha256" line per entry (signature files
# excluded), sorted by entry name. Must match
# NxPackage.v2SignedText and the ModuleKit's nxpack/pack.sh.
# Hosts without the v2 verifier (5.0.21 and older) refuse a package
# that carries signature-v2.bin, so the pack scripts only call this
# with NX_SIGN_V2=1.
set -euo pipefail
PKG="$1" KEY="$2"
TEXT="$(mktemp)"
trap 'rm -f "$TEXT"' EXIT
{
  printf 'NXSIG2\n'
  (cd "$PKG" && find . -type f ! -name signature.bin ! -name signature-v2.bin \
      | sed 's|^\./||' | LC_ALL=C sort) | while IFS= read -r e; do
    printf '%s %s %s\n' "$e" "$(wc -c < "$PKG/$e" | tr -d ' ')" \
      "$(sha256sum "$PKG/$e" | cut -d' ' -f1)"
  done
} > "$TEXT"
openssl dgst -sha256 -sign "$KEY" -out "$PKG/signature-v2.bin" "$TEXT"
