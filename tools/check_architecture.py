"""独立前置的分层、端侧与公开文本门禁。作者：mryt233"""
from __future__ import annotations

import re
import sys
from pathlib import Path

from project_env import ROOT, FRAMEWORK

LAYERS = ['pure', 'loader', 'game', 'client']
SIDES = ['fabric', 'neoforge']
EDGES = {layer: set(LAYERS[:i]) for i, layer in enumerate(LAYERS)} | {side: set(LAYERS) for side in SIDES}
NAMESPACE = 'cn.blockforge.orient.framework.'
JAVA_TOKENS = re.compile(r'//[^\n]*|/\*[\s\S]*?\*/|"""[\s\S]*?"""|"(?:\\.|[^"\\])*"|\'(?:\\.|[^\'\\])*\'')
FOREIGN = re.compile(r'\b(?:cn\.blockforge\.generated\.|net\.minecraftforge\.)')
PLATFORM = re.compile(r'\b(?:net\.fabricmc\.|net\.neoforged\.)')
CLIENT = re.compile(r'\b(?:net\.minecraft\.client\.|net\.fabricmc\.[\w.]*\.client\.|net\.neoforged\.[\w.]*\.client\.|'
                    + re.escape(NAMESPACE) + r'client\.)')
CLIENT_ADAPTERS = {'FabricClientContent', 'FabricClientNetworkHandlers', 'NeoForgeClientContent', 'NeoForgeClientEvents'}
ADAPTER_REFS = re.compile(r'\b(?:' + '|'.join(sorted(CLIENT_ADAPTERS)) + r')\b')
# 既有桥仅能从相应端侧分支进入。去掉这些窄调用片段后，不许可其他客户端接线。
GUARDED = {
    'FabricFrameworkPlatform': [r'if\s*\(isClient\)\s*\{\s*FabricClientNetworkHandlers\.installLifecycle\(\);\s*\}'],
    'FabricNetworkApi': [r'if\s*\(isClient\(\)\)\s*\{\s*FabricClientNetworkHandlers\.registerHello\(this::verify\);\s*\}',
                         r'if\s*\(clientHandler != null && isClient\(\)\)\s*\{\s*FabricClientNetworkHandlers\.registerS2C\(type, clientHandler\);\s*\}',
                         r'if\s*\(!isClient\(\)\)\s*\{\s*throw new IllegalStateException\(\s*\);\s*\}\s*FabricClientNetworkHandlers\.send\(payload\);'],
    'NeoForgeFrameworkPlatform': [r'if\s*\(FMLEnvironment\.dist\.isClient\(\)\)\s*\{\s*NeoForgeClientEvents\.installLifecycle\(modBus\);\s*\}'],
}


def erase(match: re.Match) -> str:
    return re.sub(r'[^\n]', ' ', match[0])


def audit_java(path: Path, module: str, source: str, main: bool) -> list[str]:
    problems = []
    code = JAVA_TOKENS.sub(erase, source)
    code = re.sub(r'[ \t]*\.[ \t]*', '.', code)
    def report(pattern: re.Pattern, text: str, issue: str) -> None:
        for hit in pattern.finditer(text):
            line = text.count('\n', 0, hit.start()) + 1
            problems.append(f'{path}:{line}: {issue}：{hit[0]}')
    report(FOREIGN, code, '引用外部内容或不支持的平台')
    if module in LAYERS:
        report(PLATFORM, code, '共享层引用加载器')
    elif module == 'fabric':
        report(re.compile(r'\bnet\.neoforged\.'), code, '跨加载器引用')
    else:
        report(re.compile(r'\bnet\.fabricmc\.'), code, '跨加载器引用')
    if module == 'pure':
        report(re.compile(r'\bnet\.minecraft\.'), code, '纯逻辑引用游戏类型')
    package = r'package\s+' + re.escape(NAMESPACE + (f'platform.{module}' if module in SIDES else module)) + r'(?=[;.])'
    if not re.search(package, code):
        problems.append(f'{path}: package 不属于 {module}')
    for dep in set(EDGES) - EDGES[module] - {module}:
        prefix = NAMESPACE + (f'platform.{dep}.' if dep in SIDES else f'{dep}.')
        report(re.compile(r'(?m)^(?!\s*package\s)[^\n]*?\b' + re.escape(prefix)), code, f'{module} 越层引用')
    if main and module != 'client' and path.stem not in CLIENT_ADAPTERS:
        report(CLIENT, code, '服务端／公共源直接引用客户端类型')
        checked = code
        for guard in GUARDED.get(path.stem, []):
            checked = re.sub(guard, erase, checked, count=1)
        report(ADAPTER_REFS, checked, '未经端侧守卫的客户端桥调用')
        if path.stem == 'FabricFrameworkPlatform' and not re.search(
            r'boolean isClient = FabricLoader\.getInstance\(\)\.getEnvironmentType\(\) == EnvType\.CLIENT;', code
        ):
            problems.append(f'{path}: 客户端安装条件不再是对应加载器的端侧判断')
        if path.stem == 'FabricNetworkApi' and not re.search(
            r'boolean isClient\(\)\s*\{\s*return FabricLoader\.getInstance\(\)\.getEnvironmentType\(\) == EnvType\.CLIENT;\s*\}', code
        ):
            problems.append(f'{path}: 网络桥客户端条件不再是对应加载器的端侧判断')
    return problems


def audit_gradle() -> list[str]:
    problems = []
    settings = (ROOT / 'settings.gradle').read_text(encoding='utf-8')
    includes = [m[1] for line in re.findall(r'^\s*include\s+([^\n]+)', settings, re.MULTILINE)
                for m in re.findall(r'([\'\"])([^\'\"]+)\1', line)]
    if sorted(includes) != sorted(EDGES):
        problems.append(f'settings.gradle: 预期且仅允许六个独立子工程，实际 {includes}')
    for module, allowed in EDGES.items():
        path = ROOT / module / 'build.gradle'
        if not path.is_file():
            problems.append(f'{module}: 缺少 build.gradle')
            continue
        source = re.sub(r'//[^\n]*|/\*[\s\S]*?\*/', '', path.read_text(encoding='utf-8'))
        uses = re.findall(r'\bproject\s*\(\s*[\'"]:(\w+)[\'"]\s*\)', source)
        if len(uses) != len(re.findall(r'\bproject\s*\(', source)):
            problems.append(f'{module}: 非静态项目路径，无法判定分层')
        if set(uses) - allowed:
            problems.append(f'{module}: 非法 Gradle 依赖 {sorted(set(uses) - allowed)}')
        if re.search(r'\.\.[/\\]|includeBuild\s*\(', source):
            problems.append(f'{module}: 不允许指向兄弟工程')
        if module == 'pure' and re.search(r'minecraft|net\.fabricmc|net\.neoforged|\bloom\b', source):
            problems.append('pure: 构建不得依赖游戏或加载器')
    return problems


TEXT_SUFFIXES = {'.java', '.gradle', '.py', '.json', '.toml', '.md', '.properties'}
# 用码位记录被禁标记，避免规则自身把这些词写进受检的公开代码。
MARKERS = ('436c61756465', '416e7468726f706963', '436f646578', '47656d696e69', '446565705365656b',
           '4f70656e4149', '436f2d417574686f7265642d4279', '43686174475054', '436f70696c6f74')
CREDITS = re.compile('|'.join(re.escape(bytes.fromhex(token).decode('ascii')) for token in MARKERS), re.I)


def audit_credits() -> tuple[int, list[str]]:
    files = [p for p in ROOT.iterdir() if p.is_file() and p.suffix in TEXT_SUFFIXES]
    files += [p for base in ['docs', 'tools', 'gradle', 'dist', *(f'{module}/src' for module in EDGES)]
              for p in (ROOT / base).rglob('*') if p.is_file() and p.suffix in TEXT_SUFFIXES]
    files += [ROOT / module / 'build.gradle' for module in EDGES if (ROOT / module / 'build.gradle').is_file()]
    problems = []
    for path in sorted(files):
        for no, line in enumerate(path.read_text(encoding='utf-8').splitlines(), 1):
            if CREDITS.search(line):
                problems.append(f'{path.relative_to(ROOT)}:{no}: 不允许的公开工具标记')
    return len(files), problems


def main() -> int:
    problems = audit_gradle()
    counts = {}
    for module in EDGES:
        ns = FRAMEWORK / (Path('platform') / module if module in SIDES else module)
        counts[module] = {}
        for scope in ('main', 'test'):
            java = ROOT / module / 'src' / scope / 'java'
            # mryt233 改：六组测试均为门禁要求，包括客户端纯逻辑覆盖。
            sources = sorted(java.rglob('*.java'))
            counts[module][scope] = len(sources)
            if not (java / ns).is_dir() or not sources:
                problems.append(f'{java.relative_to(ROOT)}: 预期源目录缺失或无 Java 文件')
            for path in sources:
                if not path.is_relative_to(java / ns):
                    problems.append(f'{path.relative_to(ROOT)}: 框架命名空间之外的 Java 文件')
                problems.extend(audit_java(path.relative_to(ROOT), module, path.read_text(encoding='utf-8'), scope == 'main'))
    lang = ROOT / 'loader/src/main/resources/assets/orient_framework/lang'
    if not lang.is_dir() or not list(lang.glob('*.json')):
        problems.append('loader: 语言资源源目录缺失或为空')
    count, credits = audit_credits()
    problems.extend(credits)
    print(f'源码 / 测试文件：{counts}')
    print(f'公开与手写文本扫描：{count} 份；不合规：{len(credits)}')
    for line in problems:
        print(line)
    print(f'架构门禁：{"通过" if not problems else "不通过"}（{len(problems)} 项问题）')
    return bool(problems)


if __name__ == '__main__':
    sys.stdout.reconfigure(encoding='utf-8')
    raise SystemExit(main())
