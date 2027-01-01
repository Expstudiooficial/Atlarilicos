#!/bin/bash
# Makes the list of apps that comes with Atlarium, so the store is full at its first start. Usage: tools/market.sh ABI
# The phone gets newer lists by itself and checks the shops' signatures. Here the slip with the right sums comes over a safe connection and its key is checked.
set -euo pipefail
cd "$(dirname "$0")/.."; abi=$1; c=out/cache/market; o=android/reef/src/main/assets/market; mkdir -p $c $o; args=(); jobs=()
fetch() { local id=$1 url=$2 key=$3; [ -f "$c/$id.json" ] && [ -n "$(find "$c/$id.json" -mmin -600)" ] && return
  curl -fsSL --retry 4 "$url/entry.jar" -o "$c/$id.jar"
  python3 -I - "$c/$id.jar" "$key" > "$c/$id.sum" <<'P'
import sys, zipfile, json, subprocess, hashlib, re
jar, key = sys.argv[1:]; z = zipfile.ZipFile(jar); rsa = [n for n in z.namelist() if re.fullmatch(r"META-INF/[^/]+\.(RSA|DSA|EC)", n)]; assert len(rsa) == 1
pem = subprocess.run(["openssl", "pkcs7", "-inform", "DER", "-print_certs"], input=z.read(rsa[0]), capture_output=True, check=True).stdout
der = subprocess.run(["openssl", "x509", "-outform", "DER"], input=pem, capture_output=True, check=True).stdout; assert hashlib.sha256(der).hexdigest() == key, "The list is signed by someone else"
i = json.loads(z.read("entry.json"))["index"]; print(i["sha256"], i["name"])
P
  read -r sum name < "$c/$id.sum"; curl -fsSL --retry 4 --compressed "$url$name" -o "$c/$id.part"; echo "$sum  $c/$id.part" | sha256sum -c --quiet; mv "$c/$id.part" "$c/$id.json"; }
# A shop that is just putting up a new list has a slip and a list that do not fit together for some minutes. Then ask again; a wrong list is never taken.
get() { local n; for n in 1 2 3 4 5 6 7 8; do (set -e; fetch "$@") & if wait $!; then return 0; fi; echo "The list of shop $1 did not fit. Trying again"; sleep 40; done; return 1; }
while IFS='|' read -r id url key; do get "$id" "$url" "$key" & jobs+=($!); args+=("$id=$c/$id.json"); done < <(python3 -I -c 'import re; t=open("crates/market/src/lib.rs").read(); k=re.search(r"MICROG_KEY: &str = \"(\w+)\"", t)[1]
for i, u, s in re.findall(r"\((\"\w\"|MICROG), \"[^\"]+\", \"(https:[^\"]+)\", (\"\w+\"|MICROG_KEY)\)", t): print(i.strip("\"").replace("MICROG", "m"), u, s.strip("\"").replace("MICROG_KEY", k), sep="|")')
for j in "${jobs[@]}"; do wait "$j"; done; [ ${#args[@]} = 3 ]
cargo run -q --release -p market --example seed -- "$o" "$abi" 37 "${args[@]}"
