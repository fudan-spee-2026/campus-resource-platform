"""Fingerprint the Flyway resources actually shipped inside each bootable JAR."""
from hashlib import sha256
import json
from pathlib import Path
from zipfile import ZipFile


def manifest(services):
    result = {}
    prefix = "BOOT-INF/classes/db/migration/"
    for module in ("m1", "m2", "m3"):
        jar, = services.glob(f"{module}-*/target/*.jar")
        with ZipFile(jar) as archive:
            files = [info for info in archive.infolist() if info.filename.startswith(prefix)
                     and info.filename.endswith(".sql")]
            resources = {info.filename[len(prefix):]: sha256(archive.read(info)).hexdigest()
                         for info in files}
            if len(files) != len(resources) or not any(name.startswith("V") for name in resources):
                raise ValueError(f"{module} 迁移资源缺失或重复")
            result[module] = resources
    return result


if __name__ == "__main__":
    print(json.dumps(manifest(Path("services")), sort_keys=True, indent=2))
