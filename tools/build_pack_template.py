"""Regenerate the compiled manifest used by Android's system package installer."""
from pathlib import Path
import os
import subprocess
import zipfile
root=Path(__file__).resolve().parents[1]
sdk=Path(os.environ["ANDROID_HOME"])
aapt=sdk/"build-tools/36.0.0"/("aapt2.exe" if os.name=="nt" else "aapt2")
temp=root/"build/engine-pack-template.apk"
temp.parent.mkdir(parents=True,exist_ok=True)
subprocess.run([aapt,"link","-I",sdk/"platforms/android-37.0/android.jar","--manifest",
                root/"tools/engine-pack/AndroidManifest.xml","-o",temp],check=True)
with zipfile.ZipFile(temp) as z:
    (root/"app/src/main/assets/engine/pack-manifest.bin").write_bytes(z.read("AndroidManifest.xml"))
