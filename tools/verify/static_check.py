#!/usr/bin/env python3
"""فحوص ساكنة بلا Android SDK. لا تغني عن الترجمة، بل تلتقط أخطاءها الشائعة. التشغيل من جذر المشروع."""
import re, sys, pathlib, sqlite3, xml.dom.minidom as dom
root = pathlib.Path('app/src')
kts = {p: p.read_text(encoding='utf-8') for p in root.rglob('*.kt')}
errors = []
def code(s):
    return re.sub(r'""".*?"""|"(\\.|[^"\\\n])*"|\'(\\.|[^\'\\])\'|//[^\n]*|/\*.*?\*/', '""', s, flags=re.S)
clean = {p: code(s) for p, s in kts.items()}
pkg = {p: (re.search(r'^package\s+([\w.]+)', s, re.M) or [None, ''])[1] for p, s in kts.items()}
DECL = re.compile(r'^(?:@[\w.]+(?:\([^)\n]*\))?\s+)*(?:(?:public|internal|data|sealed|enum|abstract|open|annotation|value|suspend|const|lateinit|inline|operator|infix)\s+)*'
                  r'(?:class|interface|object|fun\s+interface|fun|val|var|typealias)\s+(?:<[^>]*>\s*)?(?:[\w.<>?*, ]+\.)?(\w+)', re.M)
top = {}
for p, s in clean.items():
    for name in DECL.findall(s): top.setdefault(name, set()).add(pkg[p])
    for name in re.findall(r'^(?:private |internal )?(?:data |enum |sealed )?(?:class|object|interface)\s+(\w+)', s, re.M): top.setdefault(name, set()).add(pkg[p])
# 1) كل import داخلي يشير إلى تصريح موجود
for p, s in clean.items():
    for imp in re.findall(r'^import\s+(ps\.mgtik\.[\w.]+)(?:\s+as\s+\w+)?\s*$', s, re.M):
        parts = imp.split('.')
        if parts[-1] in ('R', 'BuildConfig'): continue
        ok = any('.'.join(parts[:i]) in top.get(parts[i], ()) for i in range(2, len(parts)))
        if not ok: errors.append(f'{p}: unresolved import {imp}')
# 2) أنواع المشروع المستعملة دون import
for p, s in clean.items():
    imports = re.findall(r'^import\s+([\w.]+?)(\.\*)?(?:\s+as\s+(\w+))?[ \t]*$', s, re.M)
    names = {a or i.split('.')[-1] for i, w, a in imports if not w}
    wild = {i for i, w, a in imports if w}
    body = re.sub(r'^(import|package)[^\n]*', '', s, flags=re.M)
    local = set(re.findall(r'\b(?:class|object|interface|typealias)\s+(\w+)', body))
    for name in set(re.findall(r'(?<![.\w])([A-Z][a-z]\w+)\b', body)):
        owners = top.get(name)
        if not owners or name in names or name in local or pkg[p] in owners or owners & wild: continue
        if re.search(r'\b%s\s*[:=]|\b(?:enum class|class)\b[^{]*\{[^}]*\b%s\b' % (name, name), body): continue
        errors.append(f'{p}: {name} used without import (declared in {sorted(owners)[0]})')
# 3) الموارد النصية
def strings(d):
    out = {}
    for f in pathlib.Path(d).glob('*.xml'):
        for e in dom.parse(str(f)).getElementsByTagName('string'):
            n = e.getAttribute('name')
            if n in out: errors.append(f'{d}: duplicate string {n}')
            out[n] = ''.join(c.toxml() for c in e.childNodes)
    return out
ar, en = strings('app/src/main/res/values'), strings('app/src/main/res/values-en-rUS')
used = {m for s in kts.values() for m in re.findall(r'(?<![\w.])R\.string\.(\w+)', s)}
for n in sorted(used - set(ar)): errors.append(f'missing string: {n}')
args = lambda v: sorted(re.findall(r'%(\d\$[sd])', v))
for n in set(ar) & set(en):
    if args(ar[n]) != args(en[n]): errors.append(f'format args differ: {n}')
# 4) كل جدول core أُضيف بترحيل يطابق الكيان (تُنفَّذ SQL فعلياً)
db = next(p for p in kts if p.name == 'MgtikCoreDatabase.kt')
con = sqlite3.connect(':memory:')
for stmt in re.findall(r'execSQL\("(CREATE (?:TABLE|(?:UNIQUE )?INDEX)[^"]*)"\)', kts[db]):
    try: con.execute(stmt)
    except sqlite3.OperationalError as e:
        if 'already exists' not in str(e) and 'no such table' not in str(e): errors.append(f'SQL: {e}: {stmt[:80]}')
snake = lambda n: re.sub(r'(?<!^)(?=[A-Z])', '_', n).lower()
for table in ('router_log_event', 'cleanup_run', 'cleanup_run_item', 'hs_user_evidence', 'router_script', 'router_script_history'):
    src = next((s for s in kts.values() if f'tableName = "{table}"' in s), None)
    if not src: continue
    seg = src[src.index(f'tableName = "{table}"'):]
    body = seg[seg.index('data class'):]
    body = body[body.index('(') + 1:]
    body = body[:re.search(r'^\)', body, re.M).start()]
    want = {}
    for m in re.finditer(r'(?:@ColumnInfo\(name = "(\w+)"\)\s*)?va[lr] (\w+): (\w+)(\?)?', body):
        col, prop, typ, null = m.groups()
        want[col or prop] = ('TEXT' if typ == 'String' else 'REAL' if typ in ('Double', 'Float') else 'INTEGER', 0 if null else 1)
    got = {r[1]: (r[2], r[3]) for r in con.execute(f'PRAGMA table_info({table})')}
    if got != want: errors.append(f'{table}: migration differs from entity: {set(got.items()) ^ set(want.items())}')
# 5) استعلامات CleanupHistoryDao تُنفَّذ على المخطط المرحَّل
dao = next((s for q, s in kts.items() if q.name == 'CleanupHistoryDao.kt'), '')
con.execute('CREATE TABLE batch (batch_id TEXT, source TEXT, router_key TEXT, created_at INTEGER)')
con.execute('CREATE TABLE batch_item (batch_id TEXT, username TEXT, state TEXT)')
for call in re.findall(r'@Query\(((?:\s*"[^"]*"\s*\+?)+)\)', dao):
    sql = ''.join(re.findall(r'"([^"]*)"', call))
    try: con.execute('EXPLAIN ' + sql, {n: 1 for n in re.findall(r':(\w+)', sql)})
    except sqlite3.Error as e: errors.append(f'DAO SQL: {e}: {sql[:80]}')
print('\n'.join(errors) or 'OK'); sys.exit(1 if errors else 0)
