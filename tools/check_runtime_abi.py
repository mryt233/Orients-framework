"""按加载器和生产映射验证前置结构及静态 ABI。作者：mryt233"""
from __future__ import annotations

import argparse
import hashlib
import io
import json
import re
import struct
import sys
import tomllib
from pathlib import Path
from zipfile import BadZipFile, ZipFile

from classfile_abi import PREFIX, PUBLIC, PROTECTED, Status, check, parse_class, visibility
from project_env import MAPPINGS, FRAMEWORK, ROOT, jdk21

LOCKED = {
    'fabric': '3fdf57340c7a6d8ba6e0cca91b87865f4f96c10a0e058b01e604597727e7619d',
    'neoforge': 'bd87d5a97baf585291ddfca8874d1a332b0d643d62798d5a9884329a7125d8bf',
}
META = {'fabric': 'fabric.mod.json', 'neoforge': 'META-INF/neoforge.mods.toml'}
LANG = 'assets/orient_framework/lang/'
MOD_ANNOTATION = b'Lnet/neoforged/fml/common/Mod;'
REFMAP = 'fabric-fabric-refmap.json'


def sha(data: bytes) -> str:
    return hashlib.sha256(data).hexdigest()


def read_archive(data: bytes, label: str) -> tuple[dict[str, bytes], set[str]]:
    with ZipFile(io.BytesIO(data)) as jar:
        names = jar.namelist()
        if len(set(names)) != len(names):
            raise ValueError(f'{label}：重复 JAR 条目')
        bad = [name for name in names if name.startswith('/') or '\\' in name or '..' in name.split('/')]
        if bad:
            raise ValueError(f'{label}：无效 JAR 路径：{bad}')
        return ({item.filename: jar.read(item) for item in jar.infolist() if not item.is_dir()},
                {item.filename for item in jar.infolist() if item.is_dir()})


def class_map(archive: dict[str, bytes]) -> dict:
    classes = {}
    for name, raw in archive.items():
        if not name.endswith('.class') or name.startswith('META-INF/'):
            continue
        cls = parse_class(raw)
        if name != f'{cls.name}.class' or cls.name in classes:
            raise ValueError(f'类的内部名与 JAR 位置不符，或存在重名：{name}')
        classes[cls.name] = cls
    return classes


def inputs(side: str, directory: Path) -> tuple[dict, bytes]:
    manifest = json.loads((directory / 'manifest.json').read_text(encoding='utf-8'))
    artifact = manifest['artifacts'][side]
    name = f"orient_framework-{side}-{manifest['runtime_version']}.jar"
    if artifact['filename'] != name or artifact['mapping'] != MAPPINGS[side]:
        raise ValueError(f'{directory.name}: 平台制品文件名或映射不符')
    data = (directory / name).read_bytes()
    if (sha(data), len(data)) != (artifact['sha256'], artifact['size_bytes']):
        raise ValueError(f'{name}: 制品清单与实际字节不符')
    return manifest, data


def metadata(side: str, data: dict) -> dict:
    if META[side] not in data or any(m in data for s, m in META.items() if s != side):
        raise ValueError(f'{side}：元数据不存在或夹带对端元数据')
    text = data[META[side]].decode('utf-8')
    return json.loads(text) if side == 'fabric' else tomllib.loads(text)


def identity(side: str, meta: dict) -> tuple[str, str]:
    if side == 'fabric':
        return meta['id'], meta['version']
    rec, = meta['mods']
    return rec['modId'], rec['version']


def semantic_meta(side: str, meta: dict, version: str) -> dict:
    if identity(side, meta) != ('orient_framework', version):
        raise ValueError(f'{side}：模组 ID 或版本不符')
    if side == 'fabric':
        return {k: v for k, v in meta.items() if k not in {'name', 'description', 'authors', 'license', 'version'}}
    ignored = {'displayName', 'description', 'authors', 'version'}
    return {**meta, 'mods': [{k: v for k, v in meta['mods'][0].items() if k not in ignored}]}


def mapping_evidence(side: str, code: dict) -> None:
    # 不能仅凭传进来的文件名推断映射；已知平台的 Minecraft 类型至少须出现对应标志。
    classes = [raw for name, raw in code.items() if name.endswith('.class')]
    intermediary = any(re.search(rb'net/minecraft/class_\d+', raw) for raw in classes)
    named = any(b'net/minecraft/resources/ResourceLocation' in raw for raw in classes)
    if (side == 'fabric' and (not intermediary or named)) or (side == 'neoforge' and (intermediary or not named)):
        raise ValueError(f'{side}：常量池未呈现预期生产映射 {MAPPINGS[side]}')


def shape_delta(old: dict, new: dict) -> tuple[int, list[str]]:
    issues = []
    count = 0
    for name, first in old.items():
        checked = {key: flags for key, flags in first.members.items() if flags & (PUBLIC | PROTECTED)}
        count += len(checked)
        current = new.get(name)
        if current is None:
            issues.append(f'历史类缺失：{name}')
            continue
        # 迁移门禁有意比仅检查名字更严格：访问、类别及继承边不可改变旧连接语义。
        if ((first.flags, first.inner_flags, first.base) != (current.flags, current.inner_flags, current.base)
                or not set(first.interfaces).issubset(current.interfaces)):
            issues.append(f'类修饰或继承关系变化：{name}')
        for key, flags in checked.items():
            got = current.members.get(key)
            if got is None:
                issues.append(f'旧成员缺失：{name}.{key[1]}{key[2]}')
            elif visibility(got) < visibility(flags) or ((flags ^ got) & ~(PUBLIC | PROTECTED)):
                issues.append(f'成员修饰不相容：{name}.{key[1]}{key[2]}')
    return count, issues


def package_delta(side: str, old: dict, new: dict, new_dirs: set, equivalent: bool) -> tuple[dict, list[str]]:
    issues = []
    added = sorted(new.keys() - old.keys())
    removed = sorted(old.keys() - new.keys())
    permitted = {'LICENSE': '独立制品携带源码许可证', 'META-INF/MANIFEST.MF': 'Gradle JAR 清单'}
    if side == 'fabric' and REFMAP in new and json.loads(new[REFMAP]) == {'mappings': {}, 'data': {}}:
        permitted[REFMAP] = '构建插件为保留类生成的空 refmap；未被任何混入配置引用'
    allowed_names = {f'{FRAMEWORK.as_posix()}/{layer}/' for layer in ('pure', 'loader', 'game', 'client')}
    allowed_names.add(f'{PREFIX}platform/{side}/')
    for name in new:
        if (name == META[side] or name in permitted or (name.startswith(LANG) and name.endswith('.json'))):
            continue
        if name.endswith('.class') and any(name.startswith(p) for p in allowed_names) and not re.search(
            r'/(?:devtest|compatApi)/|(?:Test|Probe)(?:\$[^/]*)?\.class$', name
        ):
            continue
        issues.append(f'未授权包条目：{name}')
    for path in new_dirs:
        if not any(name.startswith(path) for name in new):
            issues.append(f'多余的空目录条目：{path}')
    old_lang = {k: v for k, v in old.items() if k.startswith(LANG)}
    new_lang = {k: v for k, v in new.items() if k.startswith(LANG)}
    if equivalent and (len(old_lang) != 10 or new_lang != old_lang):
        issues.append('10 语资源不是冻结原件逐字节复现')
    if equivalent:
        issues.extend(f'不是等价迁移允许的新增条目：{name}' for name in added if name not in permitted)
        issues.extend(f'旧条目缺失：{name}' for name in removed)
    if side == 'fabric':
        meta = metadata(side, new)
        entry = PREFIX + 'platform/fabric/FabricFrameworkRuntime'
        if meta['entrypoints'] != {'main': [entry.replace('/', '.')]} or entry + '.class' not in new:
            issues.append('Fabric 主入口缺失或不唯一')
        if 'mixins' in meta or f'{PREFIX}platform/fabric/mixin/BlockEntityRenderDataMixin.class' not in new:
            issues.append('Fabric 意外启用混入或遗失历史混入类')
    else:
        annotated = [n for n, raw in new.items() if n.endswith('.class') and MOD_ANNOTATION in raw]
        entry = f'{PREFIX}platform/neoforge/NeoForgeFrameworkRuntime.class'
        if annotated != [entry] or b'orient_framework' not in new.get(entry, b''):
            issues.append('NeoForge @Mod 入口线索不正确或不唯一')
    if new.get('LICENSE') != (ROOT / 'LICENSE').read_bytes():
        issues.append('候选未携带原样许可证')
    return dict(old_entries=len(old), new_entries=len(new) + len(new_dirs),
                allowed_added={n: permitted[n] for n in added if n in permitted},
                added_directories=sorted(new_dirs), removed_entries=removed,
                matching_languages=sum(old_lang.get(n) == raw for n, raw in new_lang.items()),
                changed_class_bytes=sorted(n for n in old.keys() & new.keys() if n.endswith('.class') and old[n] != new[n])), issues


def inspect_consumer(side: str, path: Path, known: dict, frozen: dict, extras: dict) -> dict:
    binary = path.read_bytes()
    entries, _ = read_archive(binary, path.name)
    meta = metadata(side, entries)
    modid, version = identity(side, meta)
    if modid == 'orient_framework':
        raise ValueError(f'{path.name}：目标不是内容消费包')
    mapping_evidence(side, {n: data for n, data in entries.items() if n.endswith('.class')})
    contents = class_map(entries)
    old = {**frozen, **{name: cls for name, cls in contents.items() if name.startswith(PREFIX)}}
    embedded = {}
    for name, item in entries.items():
        if not re.fullmatch(r'META-INF/(?:jars|jarjar)/orient_framework[^/]*\.jar', name):
            continue
        jar, _ = read_archive(item, name)
        if identity(side, metadata(side, jar))[0] != 'orient_framework':
            raise ValueError(f'{path.name}：内嵌前置 ID 不正确')
        old.update(class_map(jar))
        embedded[name] = sha(item)
    consumers = {name: cls for name, cls in contents.items() if not name.startswith(PREFIX)}
    types = {**extras, **consumers, **known}
    issues = set()
    used = set()
    for caller, cls in consumers.items():
        for ref in cls.refs:
            used.add((ref.kind, ref.owner, ref.name, ref.desc))
            status, why = check(types, old, caller, ref)
            if status != Status.HIT:
                issues.add(f'{status.value}：{ref.owner}.{ref.name}{ref.desc}（{why}；{caller}）')
    if not used:
        issues.add('未验证：未发现前置常量池引用')
    return dict(path=str(path), modid=modid, version=version, sha256=sha(binary), embedded=embedded,
                classes=len({r[1] for r in used}), members=sum(r[0] != 'class' for r in used), issues=sorted(issues))


def verify(args) -> dict:
    side = args.side
    old_meta, old_bin = inputs(side, args.frozen)
    new_meta, new_bin = inputs(side, args.candidate)
    if (old_meta.get('runtime_version'), old_meta.get('mc_version'), old_meta.get('immutable'), sha(old_bin)) != (
        '0.2.2', '1.21.1', True, LOCKED[side]
    ):
        raise ValueError('不是锁定的 1.21.1 / 0.2.2 冻结原件')
    keys = ['mc_version', 'api_version', 'protocol_version'] + (['runtime_version'] if args.equivalent else [])
    if any(old_meta[k] != new_meta[k] for k in keys):
        raise ValueError('MC、API、协议或等价试包的运行时版本变化')
    old, _ = read_archive(old_bin, 'frozen')
    new, dirs = read_archive(new_bin, 'candidate')
    mapping_evidence(side, old)
    mapping_evidence(side, new)
    package, issues = package_delta(side, old, new, dirs, args.equivalent)
    # mryt233 改：新版本仍可单独锁语言字节与未启用的旧混入，不要求全包等价。
    frozen_language = {k: v for k, v in old.items() if k.startswith(LANG)}
    candidate_language = {k: v for k, v in new.items() if k.startswith(LANG)}
    resources = dict(required=args.require_frozen_resources or args.equivalent,
                     expected_language_count=10, actual_language_count=len(candidate_language),
                     frozen_language_bytes=len(frozen_language) == 10 and frozen_language == candidate_language,
                     fabric_historical_mixin_unchanged=None, fabric_mixin_inactive=None)
    if resources['required'] and not resources['frozen_language_bytes'] and not args.equivalent:
        issues.append('10 语资源必须与冻结原件逐字节一致')
    if side == 'fabric':
        mixin_path = f'{PREFIX}platform/fabric/mixin/BlockEntityRenderDataMixin.class'
        resources['fabric_mixin_inactive'] = mixin_path in new and 'mixins' not in metadata(side, new)
        resources['fabric_historical_mixin_unchanged'] = mixin_path in old and new.get(mixin_path) == old[mixin_path]
        if args.require_frozen_resources and not (resources['fabric_mixin_inactive'] and resources['fabric_historical_mixin_unchanged']):
            issues.append('Fabric 历史混入必须保持原类字节并且不激活')
    if semantic_meta(side, metadata(side, old), old_meta['runtime_version']) != semantic_meta(
            side, metadata(side, new), new_meta['runtime_version']):
        issues.append('入口或平台依赖语义变化')
    old_classes, new_classes = class_map(old), class_map(new)
    count, shape_issues = shape_delta(old_classes, new_classes)
    issues.extend(shape_issues)
    install = f'{PREFIX}platform/fabric/FabricFrameworkPlatform'
    registration = f'{PREFIX}game/Hooks$Registration'
    key_symbols = {registration: registration in new_classes}
    if side == 'fabric':
        flags = new_classes[install].members.get(('method', 'install', '()V'), 0) if install in new_classes else 0
        key_symbols[install + '.install()V'] = flags & 9 == 9
        mixin = f'{PREFIX}platform/fabric/mixin/BlockEntityRenderDataMixin'
        key_symbols[mixin] = mixin in new_classes
    if not all(key_symbols.values()):
        issues.append('关键旧符号未全部保留')
    extras = {}
    for path in args.classpath:
        arc, _ = read_archive(path.read_bytes(), path.name)
        extras.update(class_map(arc))
    if args.consumer:
        with ZipFile(jdk21() / 'jmods/java.base.jmod') as z:
            obj = parse_class(z.read('classes/java/lang/Object.class'))
        extras[obj.name] = obj
        old_classes[obj.name] = obj
    consumers = [inspect_consumer(side, path, new_classes, old_classes, extras) for path in args.consumer]
    passed = not issues and all(not result['issues'] for result in consumers)
    return dict(author='mryt233', status='passed' if passed else 'failed', side=side, mapping=MAPPINGS[side],
                candidate_sha256=sha(new_bin), frozen_sha256=sha(old_bin), old_classes=len(old_classes) - bool(args.consumer),
                public_protected_members=count, key_symbols=key_symbols, package=package, resources=resources,
                issues=issues, consumers=consumers)


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--side', required=True, choices=MAPPINGS)
    parser.add_argument('--candidate', required=True, type=Path, help='双端试包或候选目录（含 manifest.json）')
    parser.add_argument('--frozen', type=Path, default=ROOT / 'dist/1.21.1/0.2.2')
    parser.add_argument('--consumer', action='append', default=[], type=Path, help='相同生产映射的未重编内容 JAR，可重复')
    parser.add_argument('--classpath', action='append', default=[], type=Path, help='可选同映射父类补齐 JAR，可重复')
    parser.add_argument('--equivalent', action='store_true', help='同版本搬迁：要求旧语言完全相同且不加类')
    parser.add_argument('--require-frozen-resources', action='store_true',
                        help='跨版本也锁 10 语言字节；Fabric 历史混入类保持原样、不激活')
    args = parser.parse_args()
    try:
        report = verify(args)
    except (OSError, ValueError, BadZipFile, KeyError, IndexError, struct.error) as error:
        report = {'status': 'unverified', 'issues': [str(error)]}
    print(json.dumps(report, ensure_ascii=False, indent=2))
    return {'passed': 0, 'failed': 1, 'unverified': 2}[report['status']]


if __name__ == '__main__':
    sys.stdout.reconfigure(encoding='utf-8')
    raise SystemExit(main())
