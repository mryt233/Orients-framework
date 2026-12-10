"""版本与隔离 Java 21 环境。作者：mryt233"""
from __future__ import annotations

import os
import re
import subprocess
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
FRAMEWORK = Path('cn/blockforge/orient/framework')
JAVA = 'java.exe' if os.name == 'nt' else 'java'
MAPPINGS = {'fabric': 'intermediary', 'neoforge': 'official'}


def one(path: Path, pattern: str) -> str:
    matches = re.findall(pattern, path.read_text(encoding='utf-8'), re.MULTILINE)
    if len(matches) != 1:
        raise ValueError(f'{path.name}：没有唯一的版本声明')
    return matches[0]


def versions() -> dict:
    loader = ROOT / 'loader/src/main/java' / FRAMEWORK / 'loader'
    api = loader / 'ApiVersion.java'
    mc = one(ROOT / 'gradle.properties', r'^minecraft_version=([\d.]+)$')
    runtime = one(api, r'^\s*public static final String RUNTIME = "([\w.-]+)";')
    if not re.fullmatch(r'\d+\.\d+\.\d+(?:[-+][\w.-]+)?', runtime):
        raise ValueError('无效运行时版本')
    return dict(mc_version=mc, runtime_version=runtime,
                api_version=one(api, r'^\s*public static final String CURRENT = "([\w.-]+)";'),
                protocol_version=int(one(loader / 'NetworkApi.java', r'^\s*(?:public static final )?int PROTOCOL_VERSION = (\d+);')))


def jdk21() -> Path:
    default = Path.home() / '.jdks/jdk-21.0.12.1+1'
    configured = os.environ.get('ORIENT_JDK21') or os.environ.get('JAVA_HOME')
    candidates = [configured] if os.environ.get('ORIENT_JDK21') else [default, configured]
    for path in candidates:
        if not path:
            continue
        home = Path(path).resolve()
        if (home / 'bin' / JAVA).is_file() and re.search(
            r'^JAVA_VERSION="21(?:[.+-][^"]*)?"$', (home / 'release').read_text(encoding='utf-8'), re.MULTILINE
        ):
            return home
    raise ValueError('未找到 JDK 21；请设置 ORIENT_JDK21')


def local_build_path(path: Path) -> Path:
    path = (ROOT / path).resolve()
    if not path.is_relative_to(ROOT / 'build') or path == ROOT / 'build':
        raise ValueError(f'必须使用工程 build/ 内的隔离路径：{path}')
    return path


def isolated_env(home: Path, temp: Path) -> dict[str, str]:
    temp = local_build_path(temp)
    temp.mkdir(parents=True, exist_ok=True)
    home = local_build_path(home)
    home.mkdir(parents=True, exist_ok=True)
    env = os.environ.copy()
    for key in ('JAVA_OPTS', 'JDK_JAVA_OPTIONS', '_JAVA_OPTIONS', 'GRADLE_OPTS'):
        env.pop(key, None)
    env.update(JAVA_HOME=str(jdk21()), TEMP=str(temp), TMP=str(temp), PYTHONDONTWRITEBYTECODE='1',
               JAVA_TOOL_OPTIONS=f'-Duser.home="{home}" -Djava.io.tmpdir="{temp}" '
               '-Dhttp.proxyHost=127.0.0.1 -Dhttp.proxyPort=1 -Dhttps.proxyHost=127.0.0.1 -Dhttps.proxyPort=1')
    return env


def gradle(tasks: list[str], gradle_home: Path) -> int:
    gradle_home = local_build_path(gradle_home)
    if not (gradle_home / 'wrapper/dists').is_dir() or not (gradle_home / 'caches/modules-2').is_dir():
        raise ValueError('隔离 Gradle 缓存未预置；不会在线补依赖')
    env = isolated_env(ROOT / 'build/java-home', ROOT / 'build/java-tmp')
    env['GRADLE_USER_HOME'] = str(gradle_home)
    wrapper = str(ROOT / ('gradlew.bat' if os.name == 'nt' else 'gradlew'))
    flags = ['--offline', '--no-daemon', '--console=plain', '--max-workers=2',
             '-Dorg.gradle.java.installations.auto-detect=false',
             '-Porg.gradle.java.installations.fromEnv=JAVA_HOME']
    command = [wrapper] if os.name == 'nt' else ['sh', wrapper]
    return subprocess.run(command + flags + tasks, cwd=ROOT, env=env).returncode
