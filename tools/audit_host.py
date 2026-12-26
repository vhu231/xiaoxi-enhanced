"""Read actual DEX descriptors for host ABI checks (JADX renames case collisions)."""
import argparse, json, re, struct, zipfile
from pathlib import Path

def read_dex(data):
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
    classes={}
    for i in range(u32(96)):
        p=u32(100)+32*i;name=types[u32(p)];superid=u32(p+8);off=u32(p+24)
        row={'super':types[superid] if superid!=0xffffffff else None,'fields':{},'methods':[]}
        classes[name]=row
        if not off:continue
        counts=[]
        for _ in range(4):n,off=leb(off);counts.append(n)
        for count in counts[:2]:
            index=0
            for _ in range(count):
                delta,off=leb(off);index+=delta;access,off=leb(off);name_,typ=fields[index];row['fields'][name_]=typ
        for count in counts[2:]:
            index=0
            for _ in range(count):
                delta,off=leb(off);index+=delta;access,off=leb(off);code,off=leb(off);row['methods'].append(methods[index])
    return classes

def apk_classes(apk):
    result={}
    with zipfile.ZipFile(apk) as z:
        for name in z.namelist():
            if re.fullmatch(r'classes\d*\.dex',name):result.update(read_dex(z.read(name)))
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

def check_runtime_abi(classes, errors):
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
    fields(ui + 'j', l=values, m=string, n=string)
    fields('V6.a', i0='F')
    method(ui + 'components.list.i', 'a', 14, {0: string, 9: 'Lkotlin/jvm/functions/Function0;', 10: composer})
    method(ui + 'components.input.G', 'c', 76, {
        16: desc(ui + 'components.input.B0'), 17: 'Lkotlin/jvm/functions/Function0;',
        66: composer, **{i: 'I' for i in range(67, 76)}})
    method(ui + 'components.input.y0', 'd', 6, {0: values, 1: 'Z', 4: composer})
    fields(ui + 'chat.Q', a=desc(ui + 'j'))
    fields('androidx.compose.runtime.internal.m', c=obj)
    method('androidx.compose.animation.l', 'd', 10, {
        6: 'Lkotlin/jvm/functions/Function3;', 7: composer, 8: 'I', 9: 'I'})
    method('androidx.compose.runtime.b', 'A', 1, {0: composer}, 'Landroidx/compose/runtime/p;')
    method('androidx.compose.runtime.b', 't', 1, {0: obj}, 'Landroidx/compose/runtime/f0;')
    for name, args in [('d0', ['I']), ('Q', []), ('o0', [obj]), ('u', [])]:
        method('androidx.compose.runtime.r', name, len(args), dict(enumerate(args)))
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
    return checks

def main():
    parser=argparse.ArgumentParser();parser.add_argument('apk');parser.add_argument('--out',default='work/host-abi-full.json');args=parser.parse_args()
    Path(args.out).parent.mkdir(parents=True,exist_ok=True)
    classes=apk_classes(args.apk);Path(args.out).write_text(json.dumps(classes,ensure_ascii=False),encoding='utf-8')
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
    runtime_checks = check_runtime_abi(classes, errors)
    print(f'DEX classes: {len(classes)}; literal ABI checks: {checks}; runtime member checks: {runtime_checks}; errors: {len(errors)}')
    for error in errors:print(error)
    raise SystemExit(bool(errors))
if __name__=='__main__':main()
