# Embrith kpm installer package / Embrith kpm 安装器包

[中文](#中文) | [English](#english)

---

## 中文

包内只有引导脚本, 几 KB. 执行 `kpm install embrith` 时, install.sh 联网拉取 GitHub 最新 Release 的 zip,
把 src/ 部署到 /mnt/us/embrith/src/, documents/*.sh 部署到 /mnt/us/documents/.
本目录与 host/ aosp/ 互不引用.

### 文件

- package/manifest.json: kpm manifest v2. id=embrith, 平台 kindlehf. 版本号是安装器自己的版本, 与 Embrith 版本无关.
- package/install.sh, launch.sh, uninstall.sh: kpm 钩子, 用 sh 执行.
- kpm-helper.py: 来自 KindleModding/KPM, CC0.

### 打包

kpm-helper.py 需要 Python 3.12 以上.

```
mkdir -p out
python3 kpm-helper.py package pack package out
```

输出 out/embrith_<manifest 里的版本>_kindlehf.kpkg. 提交到 KindleModding/repo 时, 按该仓库的流程用 `repo add` 加入.

### 卸载

- 删除: /mnt/us/system/embrith 整个目录, /mnt/us/embrith/src, /mnt/us/documents 里的 embrith 菜单脚本.
- 保留: /mnt/us/embrith 下的 data (安卓容器数据), settings, logs. 需要清除时手动删除 /mnt/us/embrith.

### 注意

- Release 里必须有一个 .zip 资产, 内含 src/ 和 documents/, src/VERSION 与 tag 一致 (tag 可带 v).
- 安装器版本不变时, kpm update 不一定会重新执行 install.sh; 要让用户更新 Embrith 本体, 重新 kpm install 或升级安装器版本号.

---

## English

The package holds only bootstrap scripts, a few KB in total. On `kpm install embrith`, install.sh downloads the zip of the
latest GitHub Release, then deploys src/ to /mnt/us/embrith/src/ and documents/*.sh to /mnt/us/documents/.
This folder does not reference host/ or aosp/.

### Files

- package/manifest.json: kpm manifest v2. id=embrith, platform kindlehf. The version is the installer's own, unrelated to the Embrith version.
- package/install.sh, launch.sh, uninstall.sh: kpm hooks, run with sh.
- kpm-helper.py: from KindleModding/KPM, CC0.

### Build

kpm-helper.py needs Python 3.12 or newer.

```
mkdir -p out
python3 kpm-helper.py package pack package out
```

The output is out/embrith_<version in manifest>_kindlehf.kpkg. To submit it to KindleModding/repo, add it with `repo add` following that repository's process.

### Uninstall

- Removed: the whole /mnt/us/system/embrith, /mnt/us/embrith/src, and the embrith menu scripts in /mnt/us/documents.
- Kept: data (Android container data), settings and logs under /mnt/us/embrith. Delete /mnt/us/embrith by hand to clear them.

### Notes

- The Release needs one .zip asset containing src/ and documents/, and src/VERSION must match the tag (the tag may start with v).
- When the installer version does not change, kpm update may not run install.sh again. To update Embrith itself, run kpm install again or raise the installer version.
