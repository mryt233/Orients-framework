"""JVM 类文件及符号解析，沿用火锅 ABI 门禁的解析逻辑。作者：mryt233"""
from __future__ import annotations

import re
import struct
from enum import Enum
from typing import NamedTuple

PREFIX = 'cn/blockforge/orient/framework/'
PUBLIC, PRIVATE, PROTECTED, STATIC, INTERFACE, ABSTRACT = 1, 2, 4, 8, 0x200, 0x400


class Status(Enum):
    HIT = '命中'
    UNKNOWN = '未验证'
    MISSING = '缺失'


class Ref(NamedTuple):
    kind: str
    owner: str
    name: str = ''
    desc: str = ''
    static: bool | None = None


class ClassInfo(NamedTuple):
    name: str
    base: str | None
    interfaces: tuple
    flags: int
    members: dict
    refs: set
    inner_flags: int | None


def u2(data, pos):
    return struct.unpack_from('>H', data, pos)[0]


def u4(data, pos):
    return struct.unpack_from('>I', data, pos)[0]


# 操作数长度不含操作码；switch 按 Code 数组起点对齐而非按 class 文件对齐。
OPERANDS = {op: 1 for op in (0x10, 0x12, *range(0x15, 0x1a), *range(0x36, 0x3b), 0xa9, 0xbc)}
OPERANDS.update(dict.fromkeys((0x11, 0x13, 0x14, 0x84, *range(0x99, 0xa9), *range(0xb2, 0xb9),
                               0xbb, 0xbd, 0xc0, 0xc1, 0xc6, 0xc7), 2))
OPERANDS.update(dict.fromkeys((0xb9, 0xba, 0xc8, 0xc9), 4))
OPERANDS[0xc5] = 3


def instructions(code):
    pos = 0
    while pos < len(code):
        op = code[pos]
        if 0xb2 <= op <= 0xb9:
            yield u2(code, pos + 1), op in (0xb2, 0xb3, 0xb8)
        if op in (0xaa, 0xab):
            start = (pos + 4) & ~3
            if op == 0xaa:
                low, high = struct.unpack_from('>ii', code, start + 4)
                if low > high:
                    raise ValueError('tableswitch 范围无效')
                pos = start + 12 + 4 * (high - low + 1)
            else:
                pos = start + 8 + 8 * u4(code, start + 4)
        elif op == 0xc4:
            pos += 6 if code[pos + 1] == 0x84 else 4
        else:
            if op > 0xc9:
                raise ValueError(f'无效操作码 {op}')
            pos += 1 + OPERANDS.get(op, 0)
        if pos > len(code):
            raise ValueError('字节码指令截断')


def parse_class(data):
    if data[:4] != b'\xca\xfe\xba\xbe':
        raise ValueError('class 文件头无效')
    count = u2(data, 8)
    pool = [None] * count
    i, pos = 1, 10
    usage = {}
    while i < count:
        tag = data[pos]
        pos += 1
        if tag == 1:
            length = u2(data, pos)
            raw = data[pos + 2:pos + 2 + length].replace(b'\xc0\x80', b'\0')
            pool[i] = (tag, raw.decode('utf-8', 'surrogatepass'))
            pos += 2 + length
        elif tag in (3, 4):
            pos += 4
        elif tag in (5, 6):
            pos += 8
            i += 1
        elif tag in (7, 8, 16, 19, 20):
            pool[i] = (tag, u2(data, pos))
            pos += 2
        elif tag in (9, 10, 11, 12, 17, 18):
            pool[i] = (tag, u2(data, pos), u2(data, pos + 2))
            pos += 4
        elif tag == 15:
            usage.setdefault(u2(data, pos + 1), set()).add(data[pos] in (2, 4, 6))
            pos += 3
        else:
            raise ValueError(f'未知常量池标签 {tag}')
        i += 1

    def cls(index):
        return pool[pool[index][1]][1]

    access, this, super_, n = struct.unpack_from('>HHHH', data, pos)
    pos += 8
    interfaces = tuple(cls(u2(data, pos + 2 * k)) for k in range(n))
    pos += 2 * n
    members = {}
    for kind in ('field', 'method'):
        n = u2(data, pos)
        pos += 2
        for _ in range(n):
            flags, name, desc, attrs = struct.unpack_from('>HHHH', data, pos)
            pos += 8
            members[kind, pool[name][1], pool[desc][1]] = flags
            for _ in range(attrs):
                attr, length = struct.unpack_from('>HI', data, pos)
                pos += 6
                if pool[attr][1] == 'Code':
                    code = data[pos + 8:pos + 8 + u4(data, pos + 4)]
                    for index, static in instructions(code):
                        usage.setdefault(index, set()).add(static)
                pos += length

    inner_flags = None
    n = u2(data, pos)
    pos += 2
    for _ in range(n):
        attr, length = struct.unpack_from('>HI', data, pos)
        pos += 6
        if pool[attr][1] == 'InnerClasses':
            for j in range(u2(data, pos)):
                index, _, _, flags = struct.unpack_from('>HHHH', data, pos + 2 + 8 * j)
                if index == this:
                    inner_flags = flags
        pos += length
    if pos != len(data):
        raise ValueError('类文件长度和属性表不符')

    refs = set()
    def add_descriptor(desc):
        for owner in re.findall(r'L(' + PREFIX + r'[^;]+);', desc):
            refs.add(Ref('class', owner))

    for _, _, desc in members:
        add_descriptor(desc)
    for index, entry in enumerate(pool):
        if not entry:
            continue
        if entry[0] == 7:
            name = cls(index)
            if name.startswith(PREFIX):
                refs.add(Ref('class', name))
            elif name.startswith('['):
                add_descriptor(name)
        elif entry[0] == 12:
            add_descriptor(pool[entry[2]][1])
        elif entry[0] == 16:
            add_descriptor(pool[entry[1]][1])
        elif entry[0] in (9, 10, 11):
            owner = cls(entry[1])
            if owner.startswith(PREFIX):
                _, name, desc = pool[entry[2]]
                kind = {9: 'field', 10: 'method', 11: 'interface'}[entry[0]]
                if pool[name][1] == '<init>':
                    kind = 'constructor'
                for static in usage.get(index, (None,)):
                    refs.add(Ref(kind, owner, pool[name][1], pool[desc][1], static))
    return ClassInfo(cls(this), cls(super_) if super_ else None, interfaces, access, members, refs, inner_flags)


def resolve(types, owner, ref):
    """返回状态及实际声明类和访问标志。未知父类可能遮住后继候选，不能跳过。"""
    key = ('field' if ref.kind == 'field' else 'method', ref.name, ref.desc)
    unknown, missing = (Status.UNKNOWN, None, None), (Status.MISSING, None, None)

    def direct(name):
        if name not in types:
            return unknown
        if key in types[name].members:
            return Status.HIT, name, types[name].members[key]
        return missing

    def field(name, seen):
        hit = direct(name)
        if hit != missing or name in seen:
            return hit
        c = types[name]
        for parent in (*c.interfaces, None if c.flags & INTERFACE else c.base):
            if parent:
                hit = field(parent, seen | {name})
                if hit != missing:
                    return hit
        return missing

    if ref.kind == 'field':
        return field(owner, set())
    if ref.kind == 'constructor':
        return direct(owner)
    parents, seen = [], set()
    while owner and owner not in seen:
        seen.add(owner)
        hit = direct(owner)
        if hit != missing:
            return hit
        c = types[owner]
        parents.extend(c.interfaces)
        if c.flags & INTERFACE:
            obj = direct('java/lang/Object')
            if obj == unknown or (obj[0] == Status.HIT and obj[2] & PUBLIC and not obj[2] & STATIC):
                return obj
            break
        owner = c.base

    candidates = {}
    for name in parents:
        if name in seen:
            continue
        seen.add(name)
        hit = direct(name)
        if hit == unknown:
            return unknown
        if hit[0] == Status.HIT and not hit[2] & (PRIVATE | STATIC):
            candidates[name] = hit
        parents.extend(types[name].interfaces)
    # 只留下最特定的超接口声明；冲突的默认实现不能证明兼容。
    supers = {base for name in candidates for base in ancestors(types, name)}
    maxima = [hit for name, hit in candidates.items() if name not in supers]
    concrete = [hit for hit in maxima if not hit[2] & ABSTRACT]
    return unknown if len(concrete) > 1 else next(iter(concrete or maxima), missing)


def ancestors(types, name):
    seen, todo = set(), [name]
    while todo:
        c = types.get(todo.pop())
        if c:
            for parent in (c.base, *c.interfaces):
                if parent and parent not in seen:
                    seen.add(parent)
                    todo.append(parent)
    return seen


def visibility(flags):
    return 3 if flags & PUBLIC else 2 if flags & PROTECTED else 0 if flags & PRIVATE else 1


def check(types, old, caller, ref):
    c = types.get(ref.owner)
    if not c:
        return Status.MISSING, '引用类不存在'
    package = caller.rpartition('/')[0]
    if not c.flags & PUBLIC and c.name.rpartition('/')[0] != package:
        return Status.MISSING, '引用类不可访问'
    if ref.kind == 'class':
        return Status.HIT, ''
    if ref.kind != 'field' and bool(c.flags & INTERFACE) != (ref.kind == 'interface'):
        return Status.MISSING, '类与接口调用种类不同'
    status, decl, flags = resolve(types, ref.owner, ref)
    if status != Status.HIT:
        return status, '无法确定继承声明' if status == Status.UNKNOWN else '没有对应声明'
    expected = ref.static
    if ref.owner in old:
        previous, _, old_flags = resolve(old, ref.owner, ref)
        if previous == Status.HIT:
            if visibility(flags) < visibility(old_flags):
                return Status.MISSING, '声明可见性降低'
            if expected is None:
                expected = bool(old_flags & STATIC)
    if expected is None:
        return Status.UNKNOWN, '没有可确认静态性的指令或旧声明'
    if expected != bool(flags & STATIC):
        return Status.MISSING, '静态与实例不符'
    if flags & PUBLIC or caller == decl:
        return Status.HIT, ''
    if not flags & PRIVATE:
        if decl.rpartition('/')[0] == package:
            return Status.HIT, ''
        if flags & PROTECTED:
            parents = ancestors(types, caller)
            if decl in parents:
                return Status.HIT, ''
            if any(name not in types for name in parents):
                return Status.UNKNOWN, '调用者的继承链不完整'
    return Status.MISSING, '成员对调用者不可访问'
