"""离线运行六组单测并打双端前置；晋升单独执行。作者：mryt233"""
from __future__ import annotations

import argparse
import hashlib
import json
import re
import sys
from pathlib import Path
from zipfile import ZipFile

from project_env import MAPPINGS, ROOT, gradle, local_build_path, versions


def sha(data: bytes) -> str:
    return hashlib.sha256(data).hexdigest()


def emit(out: Path, artifacts: dict[str, bytes], manifest: dict) -> None:
    # 独占创建目录和每个文件；清单最后写，未完成的一律不是有效发布目录。
    out.mkdir(parents=True, exist_ok=False)
    for filename, data in artifacts.items():
        with (out / filename).open('xb') as file:
            file.write(data)
    with (out / 'manifest.json').open('x', encoding='utf-8', newline='\n') as file:
        json.dump(manifest, file, ensure_ascii=False, indent=2)
        file.write('\n')


def filename(side: str, ver: dict) -> str:
    return f"orient_framework-{side}-{ver['runtime_version']}.jar"


def build(out: Path, ver: dict, trial: bool, gradle_home: Path) -> int:
    if out.exists() or out.is_symlink():
        raise ValueError(f'输出目录已存在，拒绝覆盖：{out}')
    # mryt233 改：制品构建统一通过根测试任务，包含 :client:test。
    status = gradle([':test', ':fabric:remapJar', ':neoforge:jar'], gradle_home)
    if status:
        return status
    manifest = dict(author='mryt233', **ver, immutable=False, kind='trial' if trial else 'candidate', artifacts={})
    artifacts = {}
    for side, mapping in MAPPINGS.items():
        name = filename(side, ver)
        source = ROOT / side / 'build/libs' / name
        data = source.read_bytes()
        with ZipFile(source) as jar:
            if jar.testzip() or not any(n.endswith('.class') for n in jar.namelist()):
                raise ValueError(f'Gradle 输出不是有效类包：{name}')
        artifacts[name] = data
        manifest['artifacts'][side] = dict(filename=name, mapping=mapping, sha256=sha(data),
                                          size_bytes=len(data), source=source.relative_to(ROOT).as_posix())
    emit(out, artifacts, manifest)
    print(f'双端试包或候选：{out}')
    return 0


def promote(candidate: Path, target: Path, ver: dict, approval: Path | None) -> int:
    if target.exists() or target.is_symlink():
        raise ValueError(f'不可变目录已存在，拒绝覆盖：{target}')
    if approval is None:
        raise ValueError('晋升必须显式提供 --approval（有授权的闸门回执）')
    # mryt233 改：0.2.4 起复核独立门禁及原始回执，不允许仅凭状态字和双端哈希晋升。
    numeric = tuple(map(int, re.match(r'^(\d+)\.(\d+)\.(\d+)', ver['runtime_version']).groups()))
    if numeric >= (0, 2, 4):
        from check_release_gate import recheck
        recheck(candidate, approval.resolve())
    evidence = json.loads(approval.read_text(encoding='utf-8'))
    manifest = json.loads((candidate / 'manifest.json').read_text(encoding='utf-8'))
    if manifest.get('kind') != 'candidate' or any(manifest.get(k) != v for k, v in ver.items()):
        raise ValueError('只允许晋升当前版本的标准候选；拒绝试包和版本错配')
    if evidence.get('status') != 'passed' or evidence.get('runtime_version') != ver['runtime_version']:
        raise ValueError('缺少当前版本的通过回执')
    artifacts = {}
    for side, mapping in MAPPINGS.items():
        name = filename(side, ver)
        item = manifest['artifacts'][side]
        data = (candidate / name).read_bytes()
        if (item['filename'], item['mapping'], item['size_bytes'], item['sha256']) != (name, mapping, len(data), sha(data)):
            raise ValueError(f'{side}：候选清单与实际字节不符')
        if evidence['sha256'].get(side) != item['sha256']:
            raise ValueError(f'{side}：闸门回执与候选哈希不符')
        artifacts[name] = data
    manifest.update(kind='promoted', immutable=True, approval_sha256=sha(approval.read_bytes()))
    emit(target, artifacts, manifest)
    print(f'双端已晋升：{target}')
    return 0


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    mode = parser.add_mutually_exclusive_group()
    mode.add_argument('--trial', type=Path, help='build/ 下的全新隔离目录，与标准候选区分')
    mode.add_argument('--promote', action='store_true', help='只晋升已验收的标准候选，不构建')
    # mryt233 改：候选标签只分隔落盘目录，并不进入 Runtime 或制品文件名。
    parser.add_argument('--candidate-label', help='标准候选目录后缀：c1、c2 或 rc<N>')
    parser.add_argument('--approval', type=Path)
    parser.add_argument('--gradle-home', type=Path, default=Path('build/g'))
    args = parser.parse_args()
    if args.approval and not args.promote:
        parser.error('--approval 只能和 --promote 一起使用')
    label = args.candidate_label
    if label is not None:
        if not re.fullmatch(r'c[12]|rc[1-9][0-9]*', label):
            parser.error('候选标签仅允许 c1、c2 或 rc<N>（N 为正整数）')
        if args.trial:
            parser.error('--candidate-label 不适用于 --trial')
        if args.promote and label in ('c1', 'c2'):
            parser.error('阶段候选不能晋升')
    try:
        ver = versions()
        rel = Path(ver['mc_version'], ver['runtime_version'])
        name = f'{rel.name}-{label}' if label else rel.name
        expected = ROOT / 'build/candidates' / rel.parent / name
        candidate = local_build_path(expected)
        if candidate != expected:
            raise ValueError('候选路径不能重定向')
        if args.promote:
            target = ROOT / 'dist' / rel
            if target.resolve() != target or target.parent.resolve() != target.parent:
                raise ValueError('dist 路径不能重定向')
            return promote(candidate, target, ver, args.approval)
        out = local_build_path(args.trial) if args.trial else candidate
        if args.trial and (ROOT / 'build/candidates').is_relative_to(out):
            raise ValueError('试包目录不能占用标准候选区')
        if args.trial and out.is_relative_to(ROOT / 'build/candidates'):
            raise ValueError('试包不能进入标准候选区')
        return build(out, ver, bool(args.trial), args.gradle_home)
    except (OSError, ValueError, KeyError) as error:
        print(f'未产出制品：{error}', file=sys.stderr)
        return 1


if __name__ == '__main__':
    sys.stdout.reconfigure(encoding='utf-8')
    sys.stderr.reconfigure(encoding='utf-8')
    raise SystemExit(main())
