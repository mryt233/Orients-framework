"""独立核验锁字节发行回执；本工具从不构建、下载或写入 dist。作者：mryt233"""
from __future__ import annotations

import argparse
import json
from pathlib import Path
import re
import struct
import sys
from xml.etree import ElementTree as ET
from zipfile import ZipFile

from check_runtime_abi import FRAMEWORK, MAPPINGS, inputs, read_archive, sha
from project_env import ROOT, local_build_path, versions

SIDES = tuple(MAPPINGS)
MODULES = {'pure','loader','game','client','fabric','neoforge'}
SCENES = {'control':(3,18),'A':(1,1),'B':(2,9),'C':(2,3),'D':(2,9),'E':(4,19)}
ERROR = re.compile(r'\[(?:[^\]]*/)?(?:ERROR|FATAL)\]')
UNWANTED = re.compile(r'(?i)probe|signature[-_]?stub|(?:^|/)(?:devtest|compatApi)(?:/|$)|^META-INF/[^/]+\.(?:SF|RSA|DSA|EC)$|(?:Test)(?:\$[^/]*)?\.class$')
RUNTIME_CLASS = FRAMEWORK.as_posix() + '/loader/ApiVersion.class'


def require(ok, message):
    if not ok:
        raise ValueError(message)


def read(path):
    return json.loads(path.read_text(encoding='utf-8'))


def digest(path):
    return sha(path.read_bytes())


def child(root, relative):
    path = root / relative
    require(path == path.resolve() and path.is_relative_to(root) and path.is_file(), f'回执路径越界、重定向或缺件：{relative}')
    return path


def passed(path):
    data = read(path)
    require(data.get('status')=='passed', f'回执未通过：{path.name}')
    return data


def verify_raw(folder, raw):
    for rel, expected in raw.items():
        require(digest(child(folder,rel))==expected, f'原始回执字节变化：{folder.name}/{rel}')
    require({'console.log','classes.log','logs/latest.log'}<=set(raw),f'{folder.name} 缺原始有效日志')
    for rel in raw.keys() & {'console.log','logs/latest.log','logs/debug.log'}:
        require(not ERROR.search(child(folder,rel).read_text(encoding='utf-8',errors='replace')),f'原始日志含 ERROR/FATAL：{folder.name}/{rel}')
    return child(folder,'console.log').read_text(encoding='utf-8',errors='replace')


def static(evidence, candidate, bound, before, proof):
    manifest_hash=bound['manifest_sha256']
    tested=passed(child(evidence,'unit-tests.json'))
    require(tested['manifest_sha256']==manifest_hash and tested['tests']==166 and set(tested['modules'])==MODULES,
            '单测回执未绑定六组共 166 项')
    require(digest(child(evidence,'build.log'))==tested['build_log_sha256'],'构建日志哈希不符')
    boot=child(evidence,'build.log').read_text(encoding='utf-8')
    require('BUILD SUCCESSFUL' in boot and '> Task :test' in boot.splitlines(),'根测试或构建成功标记缺失')
    for module, row in tested['modules'].items():
        require(boot.splitlines().count(f'> Task :{module}:test')==1,f'{module} 不是本轮实际执行')
        require(not any(row[k] for k in ('errors','failures','skipped')),f'{module} 单测未全通过')
        cases=[]
        for name, expected in row['receipts'].items():
            file=child(evidence,name)
            require(digest(file)==expected,f'{name} JUnit 字节变化')
            suite=ET.parse(file).getroot()
            require(not any(int(suite.attrib[k]) for k in ('errors','failures','skipped')),f'{name} 不是全绿 JUnit 回执')
            cases.extend([t.attrib['classname'],t.attrib['name']] for t in suite.findall('testcase'))
        require(len(cases)==row['tests'] and sorted(cases)==before['test_cases'][module],f'{module} 缺定稿用例')
    require(sum(r['tests'] for r in tested['modules'].values())==tested['tests'],'全量单测计数不符')
    require('架构门禁：通过（0 项问题）' in child(evidence,'architecture.log').read_text(encoding='utf-8'),'架构未通过')
    isolation=passed(child(evidence,'client-isolation.json'))
    signing=passed(child(evidence,'signing.json'))
    require(signing['violations']==0 and signing['project_text_files']>0 and signing['evidence_source_files']>0,'全仓署名未通过')
    artifacts={}
    for side in SIDES:
        current=bound['artifacts'][side]; current_hash=current['sha256']
        _,binary=inputs(side,candidate)
        files,_=read_archive(binary,'frozen candidate')
        require(sha(binary)==current_hash and sha(files[RUNTIME_CLASS])==current['class_sha256'],f'{side} 候选锁不符')
        require(not any(UNWANTED.search(n) for n in files),f'{side} 终包发现探针、签名桩、测试或其他禁止条目')
        iso=isolation['sides'][side]
        require(iso['sha256']==current_hash and not iso['issues'] and all(iso['inspected_common_and_platform'].values()),f'{side} 隔离回执不符')
        abi=passed(child(evidence,f'abi-{side}.json'))
        res=abi['resources']
        required={'frozen_language_bytes':True,'actual_language_count':10,'required':True}
        if side=='fabric': required.update(fabric_historical_mixin_unchanged=True,fabric_mixin_inactive=True)
        require(abi['candidate_sha256']==current_hash and not abi['issues'] and all(abi['key_symbols'].values())
                and all(res[k]==v for k,v in required.items()),f'{side} 历史 ABI/资源不通过')
        historical=before['samples'][side]
        require(len(abi['consumers'])==len(historical)==3 and {r['sha256'] for r in abi['consumers']}=={r['sha256'] for r in historical.values()}
                and not any(r['issues'] for r in abi['consumers']),f'{side} 非锁定旧包或未全通过')
        for sample in historical.values():
            require(digest(child(ROOT.parent,sample['path']))==sample['sha256'],f'{side} 历史包字节已变化')
        artifacts[side]=abi['frozen_sha256']
    for name in ('build.log','unit-tests.json','architecture.log','client-isolation.json','abi-fabric.json','abi-neoforge.json','signing.json'):
        proof[name]=digest(child(evidence,name))
    return artifacts


def runtime(evidence, root, bound, control, before, probe, proof, *, client):
    index_path=child(evidence,root+'/index.json')
    index=passed(index_path)
    require(index['manifest_sha256']==bound['manifest_sha256'],'矩阵与候选清单不符')
    expected={(side,scene) for side in SIDES for scene in (('client',) if client else SCENES)}
    rows=index['entries']
    keys={(r['side'],r.get('scene','client')) for r in rows}
    require(len(rows)==len(keys) and keys==expected,'双端场次缺失或重复')
    windows=[]
    counts={}
    for entry in rows:
        side,scene=entry['side'],entry.get('scene','client')
        path=child(evidence,entry['file'])
        require(path.is_relative_to(index_path.parent) and digest(path)==entry['sha256'] and entry['status']=='passed',f'{side}-{scene} 场次回执异常')
        data=passed(path)
        require(data['side']==side and data.get('scene','client')==scene and data['exit_code']==0 and not any(data['errors'].values()),f'{side}-{scene} 退出或日志不符')
        windows.append((data['started_at_ns'],data['ended_at_ns'],side))
        locked=bound['artifacts'][side]
        require(data['manifest_sha256']==bound['manifest_sha256'] and data['tested_rc_sha256']==locked['sha256'],f'{side}-{scene} 未绑定 RC1')
        log=verify_raw(path.parent,data['raw'])
        require('All dimensions are saved' in log,f'{side}-{scene} 没有原始保存证据')
        for name, expected_hash in data['mods'].items():
            require('/' not in name and '\\' not in name and digest(child(path.parent,'mods/'+name))==expected_hash,
                    f'{side}-{scene} 的运行模组字节变化')
        if client:
            require(locked['sha256'] in data['mods'].values() and probe[side]['raw_sha256'] in data['mods'].values()
                    and len(data['mods'])==(3 if side=='fabric' else 2),f'{side} 客户端装载有误')
            require(len(data['sounds_before'])==10 and set(data['sounds_before'].values())=={'0.0'},f'{side} 未静音')
            require(len(data['wire'])==4 and data['counts'] and all(n==1 for n in data['counts'].values())
                    and log.count('[ORIENT-C3] client_complete joins=1 login_sent=1 login_received=1 reload_sent=1 reload_received=1')==1
                    and log.count('[ORIENT-C3] client_saved integrated_shutdown=true')==1,
                    f'{side} 真玩家登录、/reload、精确收发或存档保存未证实')
            require(len(data['loaded_source'])==1 and len(data['selected'])==1 and data['selected'][0][3]==locked['class_sha256'],f'{side} 客户端选版不符')
            require(data['key_fixture_requests']>0 and data['profile_fixture_requests']>0,f'{side} 回环离线夹具未闭环')
            raw=child(path.parent,'screen.png').read_bytes()
            require(raw[:8]==b'\x89PNG\r\n\x1a\n' and raw[12:16]==b'IHDR' and 'screen.png' in data['raw']
                    and list(struct.unpack('>II',raw[16:24]))==data['screenshot_dimensions'],f'{side} 缺原始 PNG 回执')
            require('saves/c3-integrated/level.dat' in data['raw'],f'{side} 真实集成存档缺失')
        else:
            wanted_keys={'control':('hotpot','noodles','cuisine'),'A':(),'B':('hotpot',),'C':('noodles',),
                         'D':('cuisine',),'E':('hotpot','noodles','cuisine')}[scene]
            inputs_expected={before['samples'][side][k]['sha256'] for k in wanted_keys}
            if scene!='control': inputs_expected.add(probe[side]['nested_probe_sha256'])
            require(inputs_expected<=set(data['mods'].values()) and len(data['mods'])==len(inputs_expected)+(side=='fabric'),f'{side}-{scene} 内容输入不符')
            selected=data['selected']
            expected_hash=control[side] if scene=='control' else locked['sha256']
            require(selected['selected_jar_sha256']==expected_hash and selected['no_client_classes_loaded']
                    and (scene=='control' or (selected['class_sha256']==locked['class_sha256']
                        and selected['loader_reported']==bound['version']['runtime_version'])),f'{side}-{scene} 实际选版或隔离不符')
            require(data['listeners']=={str(data[k]):f'127.0.0.1:{data[k]}' for k in ('game_port','rcon_port')}
                    and len(data['listeners'])==2 and 'stopping' in data['stop'].lower() and len(data['inits'])==1,
                    f'{side}-{scene} 监听、初始化或 RCON 停服不符')
            require(set(data['stats'])=={'server-started','server-stopped'} and
                    all((len(s['modules']),len(s['channels']))==SCENES[scene]
                        and s['runtime']['init']==s['runtime']['installs']=='1' for s in data['stats'].values()),f'{side}-{scene} 启动计数不符')
            if scene=='A':
                extra=data['c1']; checks=extra['inspect']
                require(len(checks)==3 and checks[1]==checks[2] and checks[0].startswith('epoch=0 live=base ')
                        and checks[1].startswith('epoch=1 live=next ') and extra['zero_players']
                        and all('players=0 trade=1 duplicate=0 placement=37 condition=1 loot=3' in l for l in checks)
                        and log.count('Failed to execute reload')==1 and log.count('[ORIENT-C3] intentional_reject epoch=1 live=next')==1,
                        f'{side} A 场真实 codec、交易或成败重载不符')
            counts.setdefault(side,{})[scene]=list(SCENES[scene])
        proof[entry['file']]=entry['sha256']
    ordered=sorted(windows)
    require(all(a<b for a,b,_ in ordered) and all(a[1]<=b[0] for a,b in zip(ordered,ordered[1:])), '实机进程有重叠')
    if client: require([r[2] for r in ordered]==list(SIDES),'客户端必须按 Fabric → NeoForge 串行')
    proof[index_path.relative_to(evidence).as_posix()]=digest(index_path)
    return ordered,counts


def approval(candidate, evidence, server_dir, client_dir, probe_lock, client_probe_lock):
    ver=versions()
    candidate=local_build_path(candidate)
    require(candidate.parent==ROOT/'build/candidates'/ver['mc_version'] and re.fullmatch(re.escape(ver['runtime_version'])+r'-rc[1-9][0-9]*',candidate.name),'不是当前版本的独立最终候选')
    evidence=local_build_path(evidence)
    bound=passed(child(evidence,'rc-lock.json'))
    require(bound['version']==ver and bound['manifest_sha256']==digest(child(candidate,'manifest.json')) and
            bound['candidate']==candidate.relative_to(ROOT).as_posix(), '候选与锁定回执不符')
    before=read(child(evidence,'boundary-before.json'))
    require(before==read(child(evidence,'boundary-prepromote.json')),'晋升前边界已变化')
    probe=passed(child(evidence,probe_lock))['artifacts']
    gui_probe=passed(child(evidence,client_probe_lock))['artifacts']
    for artifacts in (probe,gui_probe):
        require(set(artifacts)==set(SIDES),'探针少端')
        for side,item in artifacts.items():
            require(item['rc_sha256']==bound['artifacts'][side]['sha256'] and
                    digest(child(evidence,item['raw']))==item['raw_sha256'],'独立探针或其编译引用字节变化')
            if 'nested_probe' in item:
                packed=child(evidence,item['nested_probe'])
                require(digest(packed)==item['nested_probe_sha256'],'嵌套探针字节变化')
                with ZipFile(packed) as jar:
                    require(sha(jar.read(item['nested_entry']))==item['rc_sha256'],'嵌套探针内层不是最终候选')
    proof={name:digest(child(evidence,name)) for name in ('rc-lock.json','boundary-before.json','boundary-prepromote.json',probe_lock,client_probe_lock)}
    control=static(evidence,candidate,bound,before,proof)
    dedicated,counts=runtime(evidence,server_dir,bound,control,before,probe,proof,client=False)
    clients,_=runtime(evidence,client_dir,bound,control,before,gui_probe,proof,client=True)
    require(dedicated[-1][1]<=clients[0][0], '专用服未退出前启动了图形客户端')
    return dict(author='mryt233',gate='locked_release_v1',status='passed',**ver,candidate=bound['candidate'],
                manifest_sha256=bound['manifest_sha256'],sha256={s:bound['artifacts'][s]['sha256'] for s in SIDES},
                server_index=server_dir,client_index=client_dir,probe_lock=probe_lock,client_probe_lock=client_probe_lock,
                server_counts=counts,receipts=proof)


def recheck(candidate, approval_path):
    document=read(approval_path)
    require(document.get('gate')=='locked_release_v1','当前 Release 候选缺独立门禁回执')
    checked=approval(candidate,approval_path.parent,document['server_index'],document['client_index'],
                     document['probe_lock'],document['client_probe_lock'])
    require(checked==document,'独立闸门回执已变化或不是本候选')


def main():
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument('--candidate',type=Path,required=True)
    p.add_argument('--evidence',type=Path,required=True)
    p.add_argument('--servers',required=True)
    p.add_argument('--clients',required=True)
    p.add_argument('--probe-lock',required=True)
    p.add_argument('--client-probe-lock',required=True)
    args=p.parse_args()
    try:
        result=approval(args.candidate,args.evidence,args.servers,args.clients,args.probe_lock,args.client_probe_lock)
        out=local_build_path(args.evidence)/f"approval-{result['runtime_version']}.json"
        with out.open('x',encoding='utf-8',newline='\n') as stream:
            json.dump(result,stream,ensure_ascii=False,indent=2)
            stream.write('\n')
        print(f'独立闸门通过：{out}')
    except (OSError,ValueError,KeyError,TypeError) as error:
        print(f'未签发晋升回执：{error}',file=sys.stderr)
        return 1
    return 0


if __name__=='__main__':
    sys.stdout.reconfigure(encoding='utf-8')
    sys.stderr.reconfigure(encoding='utf-8')
    raise SystemExit(main())
