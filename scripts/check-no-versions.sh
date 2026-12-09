#!/usr/bin/env bash
# CP-P0-02 / ADR-001 section 4: module POMs must not declare <version> on dependencies.
# Versions come from buddyai-bom. Scans every pom.xml except the root parent and the BOM itself.
# Checks <dependencies> and <dependencyManagement> blocks, but not <parent>, <plugins> or <build>.
set -euo pipefail

root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$root"

# Allowed exceptions: in <dependencyManagement>, a pom import of spring-boot-dependencies at
# ${spring-boot.version}, or a re-import of buddyai-bom at ${project.version} (core-app and surfaces
# re-import buddyai-bom before Spring Boot so buddyai-bom versions win).
status=0
while IFS= read -r pom; do
  out="$(python3 -I - "$pom" <<'PY'
import sys
import xml.etree.ElementTree as ET

ns = {"m": "http://maven.apache.org/POM/4.0.0"}
tree = ET.parse(sys.argv[1])
root = tree.getroot()
bad = []
def walk(node, path):
    for child in node:
        tag = child.tag.split('}')[1]
        yield child, path + [tag]
        yield from walk(child, path + [tag])

for el, path in walk(root, []):
    if path[-1] != "dependency":
        continue
    if "plugins" in path:  # plugin-level dependencies are not module dependencies
        continue
    ver = el.find("m:version", ns)
    if ver is None:
        continue
    aid = el.find("m:artifactId", ns)
    typ = el.find("m:type", ns)
    scope = el.find("m:scope", ns)
    imported_boot = (
        path[:2] == ["dependencyManagement", "dependencies"]
        and typ is not None and typ.text == "pom"
        and scope is not None and scope.text == "import"
        and aid is not None and aid.text == "spring-boot-dependencies"
        and ver.text == "${spring-boot.version}"
    )
    imported_own_bom = (
        path[:2] == ["dependencyManagement", "dependencies"]
        and typ is not None and typ.text == "pom"
        and scope is not None and scope.text == "import"
        and aid is not None and aid.text == "buddyai-bom"
        and ver.text == "${project.version}"
    )
    if imported_boot or imported_own_bom:
        continue
    bad.append("%s:%s" % ("/".join(path[:-1]), aid.text if aid is not None else "?"))
for b in bad:
    print(b)
PY
)"
  if [ -n "$out" ]; then
    while IFS= read -r line; do
      echo "ERROR: $pom declares a dependency <version>: $line" >&2
    done <<<"$out"
    status=1
  fi
done < <(find . -name pom.xml -not -path './pom.xml' -not -path './bom/pom.xml' -not -path '*/target/*' -not -path '*/src/it/*' -not -path './spikes/*' -not -path './mobile/*' -not -path './.git/*' | sort)

if [ "$status" -eq 0 ]; then
  echo "check-no-versions: OK (no dependency <version> in module POMs)"
fi
exit "$status"
