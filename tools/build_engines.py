"""Rebuild the two Android PIE executables from third_party/pikafish using NDK r28c."""
from pathlib import Path
from concurrent.futures import ThreadPoolExecutor
import os
import platform
import subprocess
import sys

root = Path(__file__).resolve().parents[1]
src = root / "third_party/pikafish/src"
out = root / "app/src/main/jniLibs"
ndk = os.environ.get("ANDROID_NDK_HOME") or str(Path(os.environ["ANDROID_HOME"]) / "ndk/28.2.13676358")
host = {"Windows":"windows-x86_64","Linux":"linux-x86_64","Darwin":"darwin-x86_64"}[platform.system()]
tools = Path(ndk) / "toolchains/llvm/prebuilt" / host / "bin"
suffix = ".exe" if os.name == "nt" else ""
compiler = tools / ("clang++"+suffix)
strip = tools / ("llvm-strip"+suffix)
files = sorted(p for p in src.rglob("*") if p.suffix in (".cpp", ".S") and "universal" not in p.parts)
targets = {
    "x86_64": ("x86_64-linux-android26", ["-msse2","-DUSE_SSE2"]),
    "arm64-v8a": ("aarch64-linux-android26", ["-DUSE_NEON=8","-DUSE_POPCNT"])
}
for abi in (sys.argv[1:] or targets):
    triple, flags = targets[abi]
    scratch = root / "build/native" / abi
    scratch.mkdir(parents=True,exist_ok=True)
    def compile_unit(source):
        obj = scratch / (source.name+".o")
        cmd = [compiler,"--target="+triple,"-std=c++17","-O3","-DNDEBUG","-DIS_64BIT",
               "-fno-exceptions","-fPIE","-pthread",*flags,"-c",source,"-o",obj]
        subprocess.run(cmd,check=True)
        return obj
    with ThreadPoolExecutor(max_workers=min(8,os.cpu_count() or 1)) as pool:
        objects=list(pool.map(compile_unit,files))
    (out/abi).mkdir(parents=True,exist_ok=True)
    binary=out/abi/"libpikafish.so"
    subprocess.run([compiler,"--target="+triple,"-pie","-static-libstdc++","-pthread","-Wl,-z,max-page-size=16384",
                    *objects,"-o",binary],check=True)
    subprocess.run([strip,binary],check=True)
    print("Built",abi,binary,flush=True)
