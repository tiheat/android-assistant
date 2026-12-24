"""Gera privacy-policy.html a partir de privacy-policy.md (so biblioteca padrao do Python 3).

Uso (da raiz do repositorio):  python3 docs/legal/build-html.py
Com --check, nao grava: sai com erro se o HTML estiver fora de sincronia com o .md.
"""
import html, os, re, sys

here = os.path.dirname(os.path.abspath(__file__))
src = os.path.join(here, "privacy-policy.md")
dst = os.path.join(here, "privacy-policy.html")
check = "--check" in sys.argv
lines = open(src, encoding="utf-8").read().split("\n")


def inline(t):
    t = html.escape(t, quote=False)
    t = re.sub(r"\[([^\]]+)\]\((https?://[^)\s]+)\)", r'<a href="\2">\1</a>', t)
    t = re.sub(r"&lt;(https?://[^&\s]+)&gt;", r'<a href="\1">\1</a>', t)
    t = re.sub(r"\*\*(.+?)\*\*", r"<strong>\1</strong>", t)
    t = re.sub(r"`([^`]+)`", r"<code>\1</code>", t)
    t = re.sub(r"\[(E-MAIL DE CONTATO|NOME LEGAL DO RESPONSÁVEL|CONFIRMAR PRAZO NO PROJETO SENTRY)\]",
               r'<mark>[\1]</mark>', t)
    # email placeholder dentro de strong
    return t


out, i, title = [], 0, ""
while i < len(lines):
    l = lines[i]
    if not l.strip():
        i += 1
    elif l.startswith("# "):
        title = l[2:]
        out.append(f"<h1>{inline(title)}</h1>")
        i += 1
    elif l.startswith("## "):
        txt = l[3:]
        sid = "s" + (re.match(r"(\d+)\.", txt).group(1) if re.match(r"(\d+)\.", txt) else "")
        out.append(f'<h2 id="{sid}">{inline(txt)}</h2>')
        i += 1
    elif l.startswith("|"):
        rows = []
        while i < len(lines) and lines[i].startswith("|"):
            rows.append([c.strip() for c in lines[i].strip().strip("|").split(" | ")])
            i += 1
        head, body = rows[0], rows[2:]
        h = "".join(f"<th>{inline(c)}</th>" for c in head)
        b = "".join("<tr>" + "".join(f"<td>{inline(c)}</td>" for c in r) + "</tr>" for r in body)
        out.append(f'<div class="t"><table><thead><tr>{h}</tr></thead><tbody>{b}</tbody></table></div>')
    elif re.match(r"(- |\d+\. )", l):
        tag = "ul" if l.startswith("- ") else "ol"
        items = []
        while i < len(lines) and re.match(r"(- |\d+\. )", lines[i]):
            items.append(re.sub(r"^(- |\d+\. )", "", lines[i]))
            i += 1
        out.append(f"<{tag}>" + "".join(f"<li>{inline(x)}</li>" for x in items) + f"</{tag}>")
    else:
        out.append(f"<p>{inline(l)}</p>")
        i += 1

css = """
:root{color-scheme:light dark;--bg:#fbf7ef;--fg:#2b2620;--mut:#6b6358;--ln:#e2d9c8;--ac:#8a5a2b;--card:#fff}
@media(prefers-color-scheme:dark){:root{--bg:#1c1915;--fg:#ece5d8;--mut:#a89f90;--ln:#3a342b;--ac:#e0b27a;--card:#25211c}}
*{box-sizing:border-box}
body{margin:0;background:var(--bg);color:var(--fg);font:16px/1.65 system-ui,-apple-system,"Segoe UI",Roboto,sans-serif}
main{max-width:50rem;margin:0 auto;padding:2rem 1.25rem 4rem}
h1{font-size:1.9rem;line-height:1.25;margin:0 0 .5rem}
h2{font-size:1.25rem;margin:2.2rem 0 .5rem;padding-top:.8rem;border-top:1px solid var(--ln)}
a{color:var(--ac)}
code{font:.9em ui-monospace,Menlo,monospace;background:var(--card);border:1px solid var(--ln);border-radius:4px;padding:0 .25em}
mark{background:#ffe9a8;color:#2b2620;padding:0 .2em;border-radius:3px}
.t{overflow-x:auto;margin:1rem 0}
table{border-collapse:collapse;width:100%;font-size:.93rem;background:var(--card)}
th,td{border:1px solid var(--ln);padding:.5rem .65rem;text-align:left;vertical-align:top}
th{background:var(--bg)}
li{margin:.25rem 0}
footer{margin-top:3rem;color:var(--mut);font-size:.85rem}
@media print{body{background:#fff;color:#000;font-size:11pt}main{max-width:none;padding:0}a{color:#000}h2{break-after:avoid}tr{break-inside:avoid}mark{background:none}}
"""
doc = f"""<!doctype html>
<html lang="pt-BR">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1">
<title>{html.escape(title)}</title>
<meta name="description" content="Política de Privacidade do aplicativo Lume - Android Assistant (com.tiago.lume).">
<style>{css}</style>
</head>
<body>
<main>
{chr(10).join(out)}
<footer>Fonte: <a href="https://github.com/tiheat/lume-android-assistant/blob/main/docs/legal/privacy-policy.md">docs/legal/privacy-policy.md</a>. Gerado a partir do Markdown.</footer>
</main>
</body>
</html>
"""
if check:
    if open(dst, encoding="utf-8").read() != doc:
        sys.exit("privacy-policy.html fora de sincronia: rode python3 docs/legal/build-html.py")
    print("ok")
else:
    open(dst, "w", encoding="utf-8").write(doc)
