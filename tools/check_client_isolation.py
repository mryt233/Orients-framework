"""静态检查双端候选的公共类与客户端原语；不启动游戏。作者：mryt233"""
from __future__ import annotations

import argparse
import json
import re
import sys
from pathlib import Path

from check_architecture import CLIENT_ADAPTERS
from check_runtime_abi import PREFIX, inputs, read_archive, sha

CLIENT = PREFIX + 'client/'
PRIMITIVES = {'UiMath', 'ScrollMetrics', 'PagePourer', 'TextFit'}
PURE = PRIMITIVES - {'TextFit'}
MC_CLIENT = 'net/minecraft/client/'
TEXT_TYPES = {'gui/Font', 'gui/GuiGraphics'}
MC_NAMES = re.compile(rb'net/minecraft/[A-Za-z0-9_$/]+|net\.minecraft\.[A-Za-z0-9_$.]+')


def intermediary_names(raw: bytes) -> dict[str, str]:
    header, *rows = raw.decode('utf-8').splitlines()
    version, namespaces = header.split('\t')[:3], header.split('\t')[3:]
    if version != ['tiny', '2', '0'] or not {'intermediary', 'named'} <= set(namespaces):
        raise ValueError('预期包含 named 与 intermediary 的 Tiny v2 映射')
    intermediate = namespaces.index('intermediary') + 1
    named = namespaces.index('named') + 1
    aliases = {}
    for line in rows:
        if line.startswith('c\t'):
            cols = line.split('\t')
            if cols[named].startswith(MC_CLIENT):
                aliases[cols[intermediate]] = cols[named]
    if not aliases or not {MC_CLIENT + name for name in TEXT_TYPES} <= set(aliases.values()):
        raise ValueError('Fabric 映射未覆盖文字绘制客户端类型')
    return aliases


def client_types(names: set[str], aliases: dict[str, str]) -> set[str]:
    result = set()
    for name in names:
        if name.startswith(MC_CLIENT):
            result.add(name)
        elif name in aliases:
            result.add(aliases[name])
        elif '$' in name and (outer := name.split('$', 1)[0]) in aliases:
            result.add(aliases[outer] + name[len(outer):])
    return result


def inspect(side: str, candidate: Path, aliases: dict[str, str]) -> dict:
    _, binary = inputs(side, candidate)
    archive, _ = read_archive(binary, side)
    issues = []
    counts = dict.fromkeys(('pure', 'loader', 'game', 'platform'), 0)
    adapters = []
    primitives = {}
    root = f'{PREFIX}platform/{side}/'
    public_entry = root + {'fabric': 'FabricFrameworkRuntime', 'neoforge': 'NeoForgeFrameworkRuntime'}[side] + '.class'
    if public_entry not in archive:
        issues.append(f'缺少公共入口：{public_entry}')
    for path, raw in archive.items():
        if not path.endswith('.class'):
            continue
        names = {hit.decode('ascii').replace('.', '/') for hit in MC_NAMES.findall(raw)}
        types = client_types(names, aliases)
        top = path.rsplit('/', 1)[-1][:-6].split('$', 1)[0]
        if path.startswith(CLIENT):
            if top not in PRIMITIVES:
                continue
            primitives[path] = sorted(types)
            if top in PURE and names:
                issues.append(f'纯原语引用游戏类型：{path} → {sorted(names)}')
            continue
        if path.startswith(root):
            if top in CLIENT_ADAPTERS:
                adapters.append(path)
                continue
            layer = 'platform'
        else:
            layer = path.removeprefix(PREFIX).split('/', 1)[0]
            if not path.startswith(PREFIX) or layer not in {'pure', 'loader', 'game'}:
                issues.append(f'未分类的类：{path}')
                continue
        counts[layer] += 1
        if types or CLIENT.encode('ascii') in raw or CLIENT.rstrip('/').replace('/', '.').encode('ascii') + b'.' in raw:
            issues.append(f'公共类引用客户端类型：{path} → {sorted(types)}')
    for name in PRIMITIVES:
        if f'{CLIENT}{name}.class' not in primitives:
            issues.append(f'缺少客户端原语：{name}')
    fit_types = set(primitives.get(f'{CLIENT}TextFit.class', []))
    if not {MC_CLIENT + name for name in TEXT_TYPES} <= fit_types:
        issues.append('没有识别到 TextFit 的 Font 与 GuiGraphics 客户端正对照')
    if not all(counts.values()):
        issues.append('公共层或平台扫描范围为空')
    return dict(sha256=sha(binary), public_entry=public_entry, inspected_common_and_platform=counts,
                existing_client_adapters_excluded=sorted(adapters), primitives=primitives, issues=issues)


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--candidate', type=Path, required=True)
    parser.add_argument('--fabric-mappings', type=Path, required=True, help='对应 Fabric 生产包的 Tiny v2 映射')
    args = parser.parse_args()
    raw = args.fabric_mappings.read_bytes()
    aliases = intermediary_names(raw)
    results = {side: inspect(side, args.candidate, aliases if side == 'fabric' else {})
               for side in ('fabric', 'neoforge')}
    passed = all(not row['issues'] for row in results.values())
    print(json.dumps(dict(author='mryt233', status='passed' if passed else 'failed', scope='static_candidate_bytecode',
                          fabric_mapping_sha256=sha(raw), fabric_mapped_client_classes=len(aliases), sides=results),
                     ensure_ascii=False, indent=2))
    return 0 if passed else 1


if __name__ == '__main__':
    sys.stdout.reconfigure(encoding='utf-8')
    raise SystemExit(main())
