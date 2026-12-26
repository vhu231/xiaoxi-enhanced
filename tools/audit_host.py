"""Read actual DEX descriptors for host ABI checks (JADX renames case collisions)."""
import argparse, json, re, struct, zipfile
from pathlib import Path

NAVIGATION = {
    'Lcom/flyme/agentos/app/common/ui/D1;': ('screen', 0x1aa7fbd9),
    'Lcom/flyme/agentos/app/common/ui/settings/K;': ('settings', 0x0d7436a3),
}

def navigation_constants(code, strings, target):
    """Check the registers feeding AnimatedContent in the two 13.2.1 scaffolds."""
    words = struct.unpack(f'<{len(code)//2}H', code)
    for end in range(7, len(words) - 2):
        # invoke-static/range {first .. first+9}, AnimatedContent(...)
        if words[end] != 0x0a77 or target(words[end+1]) != ('Landroidx/compose/animation/c;', 'b'):
            continue
        first = words[end+2]
        for p in range(end-7, -1, -1):
            # const key, invoke-static {key, body, composer}, move-result-object first+6
            reg = words[p+5] & 15
            if (words[p] != (reg << 8 | 0x14) or words[p+3] != 0x3071
                    or words[p+6] != ((first+6) << 8 | 0x0c)
                    or target(words[p+4]) != ('Landroidx/compose/runtime/internal/n;', 'e')):
                continue
            values = {6: words[p+1] | words[p+2] << 16}
            # Read the label and the two mask registers between these calls.
            for i in range(p+7, end-1):
                op, slot = words[i] & 255, (words[i] >> 8) - first
                value = words[i+1]
                if op in (0x14, 0x1b):  # const or const-string/jumbo
                    value |= words[i+2] << 16
                if slot == 4 and op in (0x1a, 0x1b) and value < len(strings):
                    values[slot] = strings[value]
                elif slot in (8, 9) and op in (0x13, 0x14):
                    values[slot] = value
            return values
    return {}

def read_dex(data, details=None):
    def u32(p): return struct.unpack_from('<I', data, p)[0]
    def u16(p): return struct.unpack_from('<H', data, p)[0]
    def leb(p):
        n=shift=0
        while True:
            b=data[p];p+=1;n|=(b&127)<<shift;shift+=7
            if b<128:return n,p
    strings=[]
    for i in range(u32(56)):
        p=u32(u32(60)+i*4);_,p=leb(p);end=data.index(0,p)
        strings.append(data[p:end].decode('utf-8','replace'))
    types=[strings[u32(u32(68)+i*4)] for i in range(u32(64))]
    protos=[]
    for i in range(u32(72)):
        p=u32(76)+12*i;off=u32(p+8)
        args=[] if off==0 else [types[u16(off+4+2*j)] for j in range(u32(off))]
        protos.append((args,types[u32(p+4)]))
    fields=[]
    for i in range(u32(80)):
        p=u32(84)+8*i;fields.append((strings[u32(p+4)],types[u16(p+2)]))
    methods=[]
    for i in range(u32(88)):
        p=u32(92)+8*i;args,ret=protos[u16(p+2)];methods.append((strings[u32(p+4)],args,ret))
    def target(index):
        if index < len(methods):
            return types[u16(u32(92)+8*index)], methods[index][0]
    classes={}
    for i in range(u32(96)):
        p=u32(100)+32*i;name=types[u32(p)];superid=u32(p+8);off=u32(p+24)
        row={'super':types[superid] if superid!=0xffffffff else None,'fields':{},'methods':[]}
        classes[name]=row
        # Collect access and interface metadata only for the reflected UI classes.
        # Keep read_dex() and --out compatible with the existing ABI snapshots.
        extra = details.get(name) if details is not None else None
        if extra is not None:
            interfaces = u32(p + 12)
            extra['flags'] = u32(p + 4)
            extra['implements'] = [] if not interfaces else [
                types[u16(interfaces + 4 + 2*j)] for j in range(u32(interfaces))]
        if not off:continue
        counts=[]
        for _ in range(4):n,off=leb(off);counts.append(n)
        for count in counts[:2]:
            index=0
            for _ in range(count):
                delta,off=leb(off);index+=delta;access,off=leb(off);name_,typ=fields[index];row['fields'][name_]=typ
                if extra is not None:
                    extra[name_, None] = access
        for count in counts[2:]:
            index=0
            for _ in range(count):
                delta,off=leb(off);index+=delta;access,off=leb(off);code,off=leb(off);row['methods'].append(methods[index])
                if extra is not None:
                    method, args, ret = methods[index]
                    extra[method, tuple(args)] = access
                    if name in NAVIGATION and method == 'invoke' and code:
                        start = code + 16
                        extra['navigation'] = navigation_constants(data[start:start + 2*u32(code + 12)], strings, target)
    return classes

def apk_classes(apk, details=None):
    result={}
    with zipfile.ZipFile(apk) as z:
        for name in z.namelist():
            if re.fullmatch(r'classes\d*\.dex',name):result.update(read_dex(z.read(name), details))
    return result

def split_args(source):
    result=[];depth=0;quote=None;escape=False;start=0
    for index,ch in enumerate(source):
        if quote:
            if escape:escape=False
            elif ch=='\\':escape=True
            elif ch==quote:quote=None
        elif ch in ('"',"'"):quote=ch
        elif ch in '({[':depth+=1
        elif ch in ')}]':
            if ch==')' and depth==0:
                result.append(source[start:index].strip())
                return result
            depth-=1
        elif ch==',' and depth==0:
            result.append(source[start:index].strip());start=index+1
    raise ValueError('Unclosed call')

def check_direct_hook_signatures(classes, source, path, errors, checks):
    literals={'String.class':'Ljava/lang/String;','Integer.class':'Ljava/lang/Integer;','OutputStream.class':'Ljava/io/OutputStream;','boolean.class':'Z','int.class':'I','long.class':'J','float.class':'F','double.class':'D'}
    for match in re.finditer(r'Xposed\.findAndHookMethod\(\s*"([\w.$]+)"\s*,\s*\w+\s*,\s*"([\w$]+)"\s*,',source):
        class_name,method_name=match.groups()
        args=split_args(source[match.end():]);expected=[]
        for arg in args[:-1]:
            arg=arg.strip()
            if arg in literals:expected.append(literals[arg]);continue
            nested=re.fullmatch(r'Reflect\.findClass\(\s*"([\w.$]+)"\s*,\s*\w+\s*\)',arg)
            expected.append('L'+nested.group(1).replace('.','/')+';' if nested else None)
        row=classes.get('L'+class_name.replace('.','/')+';',{})
        checks+=1
        found=False
        for actual_name,actual_args,_ in row.get('methods',[]):
            if actual_name!=method_name or len(actual_args)!=len(expected):continue
            if all(want is None or have==want for have,want in zip(actual_args,expected)):
                found=True;break
        if not found:errors.append(f'{path.name}: signature {class_name}.{method_name}{tuple(expected)}')
    return checks

def flyme_contract():
    """Exact signatures used by the host-backed Compose pages and chat controls."""
    compose = 'androidx.compose.'
    rt, view = compose + 'runtime.', compose + 'ui.'
    foundation, material = compose + 'foundation.', compose + 'material3.'
    layout, text = foundation + 'layout.', view + 'text.'
    animation = compose + 'animation.'
    ui = 'com.flyme.agentos.app.common.ui.'
    components, dialog = ui + 'components.', ui + 'components.dialog.'
    helpers = 'com.google.android.gms.internal.mlkit_vision_common.'
    obj, string = 'java.lang.Object', 'java.lang.String'
    fn = ['kotlin.jvm.functions.Function' + str(i) for i in range(5)]
    composer, slot = rt + 'm', rt + 'internal.m'
    mod, modifier, color = view + 'q', view + 'n', view + 'graphics.A'
    insets = layout + 'W0'
    painter = view + 'graphics.painter.c'
    members = {}

    def desc(name):
        return name if len(name) == 1 else 'L' + name.replace('.', '/') + ';'

    def method(owner, name, args=(), result='V', static=True):
        key = name, tuple(map(desc, args))
        members.setdefault(desc(owner), {})[key] = (desc(result), static and name != '<init>')

    def fields(owner, static=False, **types):
        row = members.setdefault(desc(owner), {})
        for name, typ in types.items():
            row[name, None] = (desc(typ), static)

    # Host.function creates proxies. The actual composer and state implementations
    # are looked up by reflection, including members inherited by ParcelableSnapshotMutableState.
    fields('kotlin.Unit', static=True, INSTANCE='kotlin.Unit')
    for arity, interface in enumerate(fn):
        method(interface, 'invoke', [obj] * arity, obj, static=False)
    method('androidx.activity.ComponentActivity', 'getViewModelStore', [],
           'androidx.lifecycle.B0', static=False)
    method(rt + 'I', 'dispose', static=False)
    method(rt + 'L', 'c', [obj, fn[1], composer])
    method(rt + 'internal.n', 'e', ['I', 'kotlin.Function', composer], slot)
    fields(slot, a='I', c=obj)
    for arity in (2, 3, 4):
        method(slot, 'invoke', [obj] * arity, obj, static=False)
    fields(rt + 'l', static=True, a=rt + 'i0')
    fields(rt + 'r', S='Z', T='J')
    for name, args, ret in (
        ('d0', ['I'], 'V'), ('Q', [], obj), ('o0', [obj], 'V'), ('u', [], 'V'),
        ('T', ['I', 'Z'], 'Z'), ('W', [], 'V'),
        ('k', [rt + 'x0'], obj), ('m', [], rt + 's0'), ('h0', [], 'V'),
        ('l', [fn[0]], 'V'), ('r0', [], 'V'), ('q', ['Z'], 'V')):
        method(rt + 'r', name, args, ret, static=False)
    method(rt + 'b', 'C', [composer, obj, fn[2]])
    method(rt + 'b', 't', [obj], rt + 'f0')
    method(rt + 'Y0', 'getValue', [], obj, static=False)
    method(rt + 'Y0', 'setValue', [obj], static=False)
    fields(view + 'platform.AndroidCompositionLocals_androidKt', static=True, a=rt + 'C', b=rt + 'e1')
    fields(material + 'N0', static=True, a=rt + 'e1')
    fields(material + 'L0', q='J', s='J', a='J', n='J', D='J', w='J')
    method(view + 'graphics.C', 'toArgb-8_81llA', ['J'], 'I')

    # The same time, date and repeat selectors are called by scheduler.I0.
    scheduler, date = ui + 'scheduler.a0', 'kotlinx.datetime.y'
    method(scheduler, 'b', ['I', 'I', composer, string, 'java.util.List', fn[0], fn[1]])
    method(scheduler, 'p', ['I', 'I', fn[2], fn[0], composer, 'I'])
    method(scheduler, 'h', [date, date, fn[1], fn[0], composer, 'I', 'I'])
    for name, arg in (('n', 'I'), ('j', 'I'), ('i', 'java.util.Set')):
        method(scheduler, name, [arg, fn[1], fn[0], composer, 'I'])
    method(date, '<init>', ['java.time.LocalDate'])
    fields('Y7.q', a='com.flyme.agentos.scheduler.model.RepeatType', b='I', c='I', d=date,
           e='I', f='java.util.Set', g='Y7.n')
    fields('Y7.i', b=date)
    fields('Y7.l', b='I')
    fields('Y7.m', static=True, INSTANCE='Y7.m')
    repeat = 'com.flyme.agentos.scheduler.model.RepeatType'
    for name in ('DAILY', 'WEEKLY', 'MONTHLY', 'WORKDAY', 'HOLIDAY'):
        fields(repeat, static=True, **{name: repeat})
    method('Y7.q', '<init>', [repeat, 'I', 'I', date, 'I', 'java.util.Set', 'Y7.n'])
    method('Y7.u', '<init>', [string, string, 'Y7.q', string, string, 'Z', 'Z', 'J', 'J', 'I'])
    engine = 'com.flyme.agentos.scheduler.engine.'
    fields('com.flyme.agentos.app.common.scheduler.skill.c', b=engine + 'i')
    fields(engine + 'a', b=engine + 'e')
    method(engine + 'e', 'b', [engine + 'e', 'Y7.u', 'J'], 'java.lang.Long')

    # Both AnimatedContent hosts supply their own transition callback and z-index.
    method(animation + 'c', 'b', [obj, mod, fn[1], view + 'e', string, fn[1], fn[4], composer, 'I', 'I'])
    for name in ('a', 'b'):
        method(animation + 'i', name, [], obj, static=False)
    for name, arity in (('D1', 3), ('settings.K', 4)):
        method(ui + name, 'invoke', [obj] * arity, obj, static=False)
    for name in ('Q1', 'settings.u'):
        fields(ui + name, c=rt + 'f0')
        method(ui + name, 'invoke', [obj], obj, static=False)
    # MainScaffold's drawer checks visibleExtraScreenId before starting a swipe.
    fields(ui + 'p2', a=ui + 'model.AppScreen')
    fields(ui + 'settings.b0', a='I')
    fields(ui + 'model.AppScreen', static=True, SETTINGS=ui + 'model.AppScreen',
           TOOLKIT=ui + 'model.AppScreen')
    fields(ui + 'R1', d=rt + 'f0', j=ui + 'sidebar.a')
    method(ui + 'b2', '<init>', ['Z', 'kotlinx.coroutines.F', ui + 'sidebar.a', 'F', 'F',
                                 rt + 'f0', 'F', 'F', 'F', rt + 'f0', rt + 'f0'])
    fields(ui + 'b2', a='Z', c=ui + 'sidebar.a', f=rt + 'f0')
    method(rt + 'd1', 'getValue', [], obj, static=False)
    method(ui + 'r2', 'a', ['F', 'Z'], animation + 'v')
    method(components + 'q', 'g', ['I', 'I', composer, fn[0], 'Z'])
    method(ui + 'T0', 'a', [animation + 'e', 'Z', 'Z', composer, 'I', 'I'])

    # Scaffold, scrollable Column and the inlined node updater.
    fields(modifier, static=True, a=modifier)
    fields(view + 'c', static=True, k=view + 'i', m=view + 'h')
    fields(view + 'node.g', static=True, b=fn[0], d=fn[2], f=fn[2], g=fn[2], j=fn[2])
    method(view + 'a', 'c', [composer, mod], mod)
    method(view + 'viewinterop.g', 'a', [fn[1], mod, fn[1], composer, 'I', 'I'])
    method(color, '<init>', ['J'])
    method(foundation + 'v0', '<init>', ['I'])
    method(foundation + 'v0', 'h', [], 'I', static=False)
    method(slot, '<init>', [obj, 'Z', 'I'])
    lazy = foundation + 'lazy.'
    method(lazy + 'LazyListState', '<init>', ['I', 'I'])
    fields(lazy + 'LazyListState', e=lazy + 'x')
    for name in ('a', 'b'):
        method(lazy + 'x', name, [], 'I', static=False)
    method(lazy + 'i', 'p', [lazy + 'i', string, fn[3], 'I'])
    method(lazy + 'i', 'q', ['I', fn[1], fn[1], slot], static=False)
    method(layout + 'z0', '<init>', ['F'] * 4)
    method(lazy + 'r', 'a', [mod, lazy + 'LazyListState', layout + 'x0', layout + 'n',
                             view + 'h', foundation + 'gestures.Y', 'Z', foundation + 'h0',
                             fn[1], composer, 'I', 'I'])
    method(foundation + 'J', 'p', [mod, foundation + 'v0',
        'com.flyme.agentos.app.phone.ui.callagent.summary.J', 'I'], mod)
    fields(layout + 'X0', b=layout + 'd', c=layout + 'd', g=layout + 'd')
    fields(layout + 'o', static=True, a=layout + 'g', c=layout + 'i')
    method(layout + 'R0', '<init>', [insets, insets])
    method(layout + 'g', 'e', [composer], layout + 'X0')
    method(layout + 'E', 'a', [layout + 'n', view + 'h', composer, 'I'], layout + 'F')
    method(layout + 'h', 'e', [composer, mod])
    method(layout + 'h', 'u', [mod, layout + 'x0'], mod)
    method(layout + 'h', 'w', [mod, 'F', 'F'], mod)
    method(layout + 'O0', 'c', [mod], mod)
    for name in ('e', 'n', 'fillMaxWidth'):
        method(layout + 'O0', name, [mod, 'F'], mod)
    method(material + 's4', 'a', [mod, slot, slot, slot, slot, 'I', 'J', 'J', insets, slot,
                                   composer, 'I', 'I'])
    method(ui + 'e', 'b', [string, fn[0], fn[0], slot, color, color, mod, 'Z', composer, 'I', 'I'])

    # Settings groups, rows, switches, actions, the native arrow painter and text.
    method(components + 'card.a', 'a', [mod, 'F', 'V6.b', 'J', slot, composer, 'I', 'I'])
    method(helpers + 'T3', 'b', [string, modifier, composer, 'I'])
    method(components + 'list.i', 'a', [string, modifier, string, slot, slot, 'Z', 'Z', 'Z',
                                        fn[0], fn[0], composer, 'I', 'I', 'I'])
    method(components + 'list.i', 'd', [string, mod, string, 'I', 'Z', fn[0], 'J', slot, composer, 'I', 'I'])
    method(components + 'list.i', 'e', [string, string, 'Z', mod, 'Z', 'I', fn[1], composer, 'I', 'I'])
    fields(components + 'toast.b', static=True, a=components + 'toast.b')
    method(components + 'toast.b', 'a', [modifier, composer, 'I'], static=False)
    method(components + 'toast.b', 'b', [string])
    method(components + 'button.b', 'a', ['I', composer, mod, string, fn[0], 'Z'])
    method(components + 'button.i', 'a', [string, fn[0], mod, 'Z', 'J', 'J', 'J', text + 'font.s',
                                          layout + 'z0', 'F', 'J', 'F', composer, 'I', 'I', 'I'])
    method('h.d', 'c', [], 'org.jetbrains.compose.resources.e')
    method('org.jetbrains.compose.resources.h', 'a', ['org.jetbrains.compose.resources.e', composer, 'I'], painter)
    method(material + 'H2', 'a', [painter, string, mod, 'J', composer, 'I', 'I'])
    method('Ck.b', 'g', ['I'], 'J')
    method(material + 'E6', 'b', [string, mod, 'J', 'J', text + 'font.q', text + 'font.s',
        text + 'font.u', 'J', 'V0.k', 'V0.j', 'J', 'I', 'Z', 'I', 'I', fn[1], text + 'V',
        composer, 'I', 'I', 'I'])

    # Text entry, password transformation and single-choice dialogs.
    method(ui + 'e', 'i', [], 'V6.b')
    method(ui + 'e', 'h', [rt + 'r'], material + 'l6')
    method(foundation + 'text.p0', '<init>', ['I', 'I', 'I'])
    method(text + 'input.t', 'd', [text + 'h'], text + 'input.H', static=False)
    method(material + 'P3', 'b', [string, fn[1], mod, 'Z', 'Z', text + 'V', slot, slot, slot,
        slot, slot, text + 'input.J', foundation + 'text.p0', foundation + 'text.o0', 'Z',
        'I', 'I', view + 'graphics.l0', material + 'l6', composer, 'I', 'I', 'I'])
    method(dialog + 'X', '<init>', ['I', fn[2]])
    method(dialog + 'p', '<init>', [string, fn[0], color, 'I'])
    method(dialog + 'T', 'l', [fn[0], 'java.util.List', dialog + 'U', string, string, string,
        dialog + 'p', dialog + 'FlymeAlertButtonRole', dialog + 'FlymeAlertButtonColor',
        dialog + 'FlymeAlertDialogGravity', 'Z', view + 'window.n', 'F', composer, 'I', 'I', 'I'])
    fields(dialog + 'FlymeAlertButtonColor', static=True, RED=dialog + 'FlymeAlertButtonColor')
    method(dialog + 'T', 'c', [fn[0], string, string, slot, 'Zd.a', dialog + 'p', dialog + 'p',
        dialog + 'FlymeAlertButtonRole', dialog + 'FlymeAlertButtonColor', dialog + 'FlymeAlertDialogGravity',
        dialog + 'Y', 'Z', 'Z', view + 'window.n', composer, 'I', 'I', 'I'])

    # Chat rows, expandable tool details and selectable text.
    method(animation + 'l', 'd', [layout + 'G', 'Z', mod, animation + 'E', animation + 'G',
        string, fn[3], composer, 'I', 'I'])
    fields(ui + 'chat.Q', a=ui + 'j')
    method(layout + 'G0', 'a', [layout + 'k', view + 'i', composer, 'I'], layout + 'I0')
    fields(layout + 'K0', static=True, a=layout + 'K0')
    method(layout + 'K0', 'weight', [mod, 'F', 'Z'], mod, static=False)
    method(foundation + 'w', 'd', [mod, 'Z', string, view + 'semantics.h', fn[0], 'I'], mod)
    method(foundation + 'w', 'f', [mod, fn[0], fn[0], 'I'], mod)
    vector = view + 'graphics.vector.g'
    method(material + 'H2', 'b', [vector, string, mod, 'J', composer, 'I', 'I'])
    for owner in ('w', 'J'):
        method(helpers + owner, 'c', [], vector)
    method(helpers + 'F2', 'b', [modifier, slot, composer, 'I'])
    fields(ui + 'j', c=string, e=ui + 'MessageStatus', l='java.util.List', m=string, n=string)
    fields(ui + 'N0', b=string)
    fields(ui + 'O0', b=string)
    fields(ui + 'P0', b='g6.E')
    fields('g6.E', b=string, c=string, d=ui + 'model.ToolCallStateUi', e=string, f=string, g=string)

    # Proxy.newProxyInstance and reflective invocation both require these type relationships.
    proxies = {desc(name) for name in fn + [rt + 'I', rt + 'f0']}
    adapters = [(desc(owner), desc(base)) for owner, base in (
        (rt + 'r', composer), (rt + 'e1', rt + 'x0'), (rt + 'C', rt + 'x0'), (modifier, mod),
        (layout + 'd', insets), (layout + 'g', layout + 'k'),
        (layout + 'R0', insets), (layout + 'i', layout + 'n'), (dialog + 'X', dialog + 'U'),
        ('V6.b', view + 'graphics.l0'), (text + 'input.t', text + 'input.J'),
        (rt + 'f0', rt + 'd1'), (rt + 'ParcelableSnapshotMutableState', rt + 'Y0'))]
    adapters.extend((desc(name), desc('kotlin.Function')) for name in fn)
    adapters.extend((desc(slot), desc(name)) for name in fn[2:])
    for name in ('settings.H', 'p2'):
        members.setdefault(desc(ui + name), {})
    for owner, _ in adapters:
        members.setdefault(owner, {})
    return members, proxies, adapters

def check_flyme_abi(classes, errors, details=None):
    members, proxies, adapters = flyme_contract()
    checks = 0
    for owner, expected in members.items():
        label = owner[1:-1].replace('/', '.')
        row = classes.get(owner)
        if row is None or not expected:
            checks += 1
            if row is None:
                errors.append(f'class {label}')
            continue
        methods = {(name, tuple(args), ret) for name, args, ret in row['methods']}
        for (name, args), (typ, static) in expected.items():
            checks += 1
            if args is None:
                actual = row['fields'].get(name)
                if actual != typ:
                    errors.append(f'field {label}.{name}: expected {typ}, got {actual}')
                    continue
            elif (name, args, typ) not in methods:
                errors.append(f'method {label}.{name}({"".join(args)}){typ}')
                continue
            if details is not None:
                flags = details[owner].get((name, args))
                if flags is None or bool(flags & 8) != static:
                    errors.append(f'{label}.{name}: expected {"static" if static else "instance"} member')
    if details is not None:
        for owner in sorted(proxies):
            checks += 1
            if not details[owner].get('flags', 0) & 0x200:
                errors.append(f'proxy {owner}: expected interface')
        for owner, base in adapters:
            checks += 1
            if classes.get(owner, {}).get('super') != base and base not in details[owner].get('implements', ()):
                errors.append(f'class {owner}: expected base {base}')
        for owner, (label, key) in NAVIGATION.items():
            values = details[owner].get('navigation', {})
            for slot, value in ((4, label), (6, key), (8, 0x1861b0), (9, 0x28)):
                checks += 1
                if values.get(slot) != value:
                    expected = hex(value) if isinstance(value, int) else value
                    errors.append(f'{owner}.invoke: AnimatedContent slot {slot}: expected {expected}, got {values.get(slot)}')
    return checks

def check_runtime_abi(classes, errors, details=None):
    """Check host members accessed through instances, coroutine state and Compose argument slots."""
    checks = 0
    app = 'com.flyme.agentos.'
    ui = app + 'app.common.ui.'
    core = app + 'agent.core.'
    domain = app + 'agent.domain.'
    compression = core + 'context.compression.'
    scheduler = app + 'app.common.scheduler.'
    string, obj = 'Ljava/lang/String;', 'Ljava/lang/Object;'
    values = 'Ljava/util/List;'
    composer = 'Landroidx/compose/runtime/m;'
    suspend = 'Lkotlin/coroutines/jvm/internal/ContinuationImpl;'

    def desc(name):
        return 'L' + name.replace('.', '/') + ';'

    def fields(owner, **expected):
        nonlocal checks
        row = classes.get(desc(owner), {}).get('fields', {})
        for name, typ in expected.items():
            checks += 1
            if row.get(name) != typ:
                errors.append(f'field {owner}.{name}: expected {typ}, got {row.get(name)}')

    def method(owner, name, arity, slots=None, returns=None):
        nonlocal checks
        checks += 1
        for candidate, args, ret in classes.get(desc(owner), {}).get('methods', []):
            if candidate != name or len(args) != arity or (returns and ret != returns):
                continue
            if all(args[i] == typ for i, typ in (slots or {}).items()):
                return
        errors.append(f'method {owner}.{name}({arity} args): slots={slots}, result={returns}')

    fields('com.google.android.gms.internal.mlkit_vision_common.A', a='Z')
    fields(app + 'app.common.viewmodel.K0', L1='Lkotlinx/coroutines/flow/X0;')
    fields(app + 'app.common.viewmodel.L', S=string)
    method(app + 'app.common.viewmodel.K0', 'W1', 3, {0: string, 1: desc(ui + 'voice.p'), 2: suspend}, obj)
    fields(app + 'app.common.viewmodel.ChatViewModel$sendMessage$streamingJob$1', **{'Z$0': 'Z', 'label': 'I'})
    method(ui + 'components.input.G', 'c', 76, {
        16: desc(ui + 'components.input.B0'), 17: 'Lkotlin/jvm/functions/Function0;',
        66: composer, **{i: 'I' for i in range(67, 76)}})
    method(ui + 'components.input.y0', 'd', 6, {0: values, 1: 'Z', 4: composer})
    method(app + 'core.config.c', 'b', 1, {0: string}, string)
    method(app + 'llm.impl.routing.n', 'b', 1, {0: 'LF6/K;'}, 'LZ6/w;')
    method(app + 'llm.impl.routing.l', 'c', 0, returns='LZ6/h;')
    method(app + 'llm.impl.routing.l', 'invalidate', 0, returns='V')
    method(app + 'llm.impl.routing.o', 'c', 2, {0: desc(app + 'core.ModelFunction'), 1: string}, 'LZ6/h;')
    fields('Z6.h', a='LF6/K;', e='LZ6/w;', f='Lc7/c0;')
    fields('Z4.q', b=desc(core + 'context.budget.ContextWindowSource'), c='I', d='I', e='I')
    method('Z4.q', '<init>', 5, {0: 'I', 1: desc(core + 'context.budget.ContextWindowSource'), 2: 'I', 3: 'I', 4: 'I'})
    fields('G9.c', b=obj)
    method('d7.a', 'a', 1, {0: 'Lc7/i;'}, 'Lc7/i;')
    fields(app + 'llm.impl.openai.k', b=string, c=string, d='Lc7/c0;')
    fields('c7.i', e=string, f=desc(app + 'llm.api.model.ChatCaller'), g=string, h='Ljava/lang/Integer;', i='Ljava/lang/Integer;')
    fields('c7.f', a=string, b=string, c=values, d='Z')
    fields('c7.l', a=string, b=values, e=string)
    fields('O6.H', a=string, e=string, g=string, h='J', m='Ljava/util/Map;')
    method('Wh.b', 'e', 1, {0: string}, 'LWh/l;')
    method(app + 'llm.impl.openai.j', 'a', 2, {0: 'Lc7/i;', 1: suspend}, obj)
    method(app + 'llm.impl.openai.j', 'd', 5, {1: 'Lkotlinx/coroutines/flow/i;', 2: 'Lc7/i;', 4: suspend})
    for suffix in ('executeChatStream$3', 'chat$2'):
        owner = app + 'llm.impl.openai.OpenAiCompatibleClient$' + suffix
        fields(owner, **{'$request': 'Lc7/i;', 'label': 'I'})
        method(owner, 'invokeSuspend', 1, {0: obj}, obj)
    for stage in ('analyze$2', 'analyzeResolvedPath$1', 'analyzeByCloudVlm$1'):
        owner = app + 'app.phone.toolprovider.FlymeImageAnalyzeProvider$' + stage
        method(owner, '<init>', 2, {0: desc(app + 'app.phone.toolprovider.B'), 1: suspend})
        method(owner, 'invokeSuspend', 1, {0: obj}, obj)
    method(core + 'context.j', '<init>', 27, {0: string, 2: string, 3: values, 8: 'Li5/d;', 9: 'I'})
    method(core + 'context.m', '<init>', 17, {8: string})
    fields(compression + 'p', j='F', k='I')
    fields(compression + 'CompressionEngine$compress$1', **{'L$0': obj, 'L$3': obj})
    method(compression + 'p', 'a', 9, {0: values, 5: string, 8: suspend}, obj)
    method(compression + 'p', 'h', 10, {0: values, 5: string}, desc(compression + 'q'))
    for name in ('i', 'j'):
        method(compression + 'k', name, 5, {1: values, 2: 'I', 4: suspend})
    method(domain + 'memory.persistence.e', 'B', 1, {0: string}, desc(app + 'session.persistence.S'))
    method(app + 'session.persistence.b', 'd', 2, {0: desc(app + 'session.persistence.B'), 1: values}, values)
    method(domain + 'memory.l', 'n', 2, {0: string, 1: suspend}, obj)
    method(domain + 'skill.install.I0', 'w', 1, {0: string}, 'Ljava/io/File;')
    method(app + 'voice.impl.tts.t', 'g', 5, {0: string, 1: 'LJ8/a0;', 2: string, 3: 'J', 4: suspend})
    fields(core + 'loop.P', T=desc(core + 'tool.X'), a=desc(app + 'llm.impl.routing.k'))
    fields(core + 'tool.X', e=string, f=string)
    method(core + 'loop.P', 'Q', 4, {0: values, 1: 'I', 2: 'Z', 3: suspend})
    method(core + 'tool.X', '<init>', 20, {7: 'Ljava/lang/Integer;', 10: 'J', 18: values, 19: string})
    method(app + 'session.q', 'x', 5, {0: desc(core + 'loop.S'), 3: 'Landroidx/lifecycle/q0;', 4: suspend})
    fields(scheduler + 'executor.n', p=desc(scheduler + 'capsule.b'))
    method(scheduler + 'executor.n', 'z', 4, {0: 'LY7/u;', 2: string, 3: suspend})
    method(scheduler + 'executor.n', 'b', 4, {0: string, 2: 'J', 3: suspend})
    method(scheduler + 'executor.n', 'c', 5, {1: desc(app + 'session.q'), 4: suspend})
    for name, arity in [('E', 3), ('K', 2), ('J', 2)]:
        method(scheduler + 'skill.c', name, arity, {-2: 'Ljava/util/Map;', -1: 'Lkotlin/coroutines/Continuation;'})
    method(domain + 'cloudskill.b2', 'f', 5, {0: desc(domain + 'cloudskill.e2')}, 'Lt5/c;')
    method('com.google.android.gms.internal.mlkit_vision_common.w4', 'G', 1, {0: 'Lt5/c;'}, desc(domain + 'cloudskill.Z0'))
    method(app + 'app.common.service.x', 'f', 1, {0: suspend}, obj)
    return checks + check_flyme_abi(classes, errors, details)

def main():
    parser=argparse.ArgumentParser();parser.add_argument('apk');parser.add_argument('--out',default='work/host-abi-full.json');args=parser.parse_args()
    Path(args.out).parent.mkdir(parents=True,exist_ok=True)
    details = {owner: {} for owner in flyme_contract()[0]}
    classes=apk_classes(args.apk, details);Path(args.out).write_text(json.dumps(classes,ensure_ascii=False),encoding='utf-8')
    errors=[];checks=0
    for path in Path('app/src/main/java').rglob('*.java'):
        source=path.read_text(encoding='utf-8-sig')
        for name in re.findall(r'(?:Host\.(?:cls|make)|capture|Reflect\.findClass)\(\s*"([\w.$]+)"',source):
            if name.startswith(('android.','java.')) or name.endswith('.'):continue
            checks+=1
            if 'L'+name.replace('.','/')+';' not in classes:errors.append(f'{path.name}: class {name}')
        for name,method in re.findall(r'hookAllMethods\(\s*Host\.cls\("([\w.$]+)"\),\s*"([\w$]+)"',source):
            checks+=1;row=classes.get('L'+name.replace('.','/')+';',{})
            if not any(m[0]==method for m in row.get('methods',[])):errors.append(f'{path.name}: method {name}.{method}')
        for match in re.finditer(r'Host.make\(\s*"([\w.$]+)"',source):
            name=match.group(1)
            if name.endswith('.'):continue
            start=match.end();depth=0;quote=None;escape=False;commas=0
            for ch in source[start:]:
                if quote:
                    if escape:escape=False
                    elif ch=='\\':escape=True
                    elif ch==quote:quote=None
                elif ch in ('"',"'"):quote=ch
                elif ch in '({[':depth+=1
                elif ch in ')}]':
                    if ch==')' and depth==0:break
                    depth-=1
                elif ch==',' and depth==0:commas+=1
            row=classes.get('L'+name.replace('.','/')+';',{})
            checks+=1
            if not any(m[0]=='<init>' and len(m[1])==commas for m in row.get('methods',[])):errors.append(f'{path.name}: constructor {name}({commas} args)')
    for path in Path('app/src/main/java').rglob('*.java'):
        checks=check_direct_hook_signatures(classes,path.read_text(encoding='utf-8-sig'),path,errors,checks)
    runtime_checks = check_runtime_abi(classes, errors, details)
    print(f'DEX classes: {len(classes)}; literal ABI checks: {checks}; runtime member checks: {runtime_checks}; errors: {len(errors)}')
    for error in errors:print(error)
    raise SystemExit(bool(errors))
if __name__=='__main__':main()
