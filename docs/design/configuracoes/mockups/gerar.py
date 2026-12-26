#!/usr/bin/env python3
"""
Mockups da proposta de redesign de Configurações (issue #86).

Gera um HTML por tela/tema em `html/` e, com `--render`, o print em WebP (Chrome headless + cwebp).
As cores vêm de `LumePalettes.kt` (tokens aprovados do Lume v2); medidas, raios e tipografia
espelham `LumeTokens.kt`/`LumeTypography.kt`. É só documentação: nada aqui entra no app.

    python3 -I docs/design/configuracoes/mockups/gerar.py --render
"""
from __future__ import annotations

import pathlib
import re
import shutil
import subprocess
import sys

HERE = pathlib.Path(__file__).resolve().parent
ROOT = HERE.parents[3]
PALETTES = ROOT / "app/src/main/java/com/tiago/androidassistant/ui/designsystem/LumePalettes.kt"
HTML = HERE / "html"
CHROME = "/Applications/Google Chrome.app/Contents/MacOS/Google Chrome"


# --------------------------------------------------------------------------------------------
# Tokens
# --------------------------------------------------------------------------------------------

def load_palettes() -> dict[str, dict[str, str]]:
    src = PALETTES.read_text()
    out: dict[str, dict[str, str]] = {}
    for m in re.finditer(r"val (\w+) = LumeColors\((.*?)\n    \)", src, re.S):
        name, body = m.group(1), m.group(2)
        colors = {}
        for k, argb in re.findall(r"(\w+) = Color\(0x([0-9A-Fa-f]{8})\)", body):
            a, rgb = int(argb[:2], 16) / 255, argb[2:]
            colors[k] = f"#{rgb}" if a >= 0.999 else f"rgba({int(rgb[0:2],16)},{int(rgb[2:4],16)},{int(rgb[4:6],16)},{a:.3f})"
        out[name] = colors
    return out


PAL = load_palettes()
THEME_NAMES = {"Creme": "Creme", "Mare": "Maré", "Lavanda": "Lavanda", "Floresta": "Floresta"}

ICONS = {
    "back": ["M15 5l-7 7l7 7"],
    "chevron": ["M9 6l6 6l-6 6"],  # proposto: LumeIcons.ChevronRight
    "expand": ["M6 9l6 6l6 -6"],
    "check": ["M5 12.5l4.5 4.5L19 7.5"],
    "warning": ["M10.3 4.2a2 2 0 0 1 3.4 0l7 12.1a2 2 0 0 1 -1.7 3H5a2 2 0 0 1 -1.7 -3Z", "M12 9.5v4", "M12 16.6v0.1"],
    "sparkle": ["M10 3.5l1.6 4.4l4.4 1.6l-4.4 1.6L10 15.5l-1.6 -4.4L4 9.5l4.4 -1.6Z",
                "M17.5 14.5l0.8 2.2l2.2 0.8l-2.2 0.8l-0.8 2.2l-0.8 -2.2l-2.2 -0.8l2.2 -0.8Z"],
    "mic": ["M12 3a3 3 0 0 1 3 3v5a3 3 0 0 1 -6 0V6a3 3 0 0 1 3 -3Z", "M5.5 11a6.5 6.5 0 0 0 13 0", "M12 17.5V21"],
    "headphones": ["M4 15v-3a8 8 0 0 1 16 0v3",
                   "M4 15h2.5a1.5 1.5 0 0 1 1.5 1.5v2a1.5 1.5 0 0 1 -1.5 1.5H5.5A1.5 1.5 0 0 1 4 18.5Z",
                   "M20 15h-2.5a1.5 1.5 0 0 0 -1.5 1.5v2a1.5 1.5 0 0 0 1.5 1.5h1A1.5 1.5 0 0 0 20 18.5Z"],
    "battery": ["M5 8h12a2 2 0 0 1 2 2v4a2 2 0 0 1 -2 2H5a2 2 0 0 1 -2 -2v-4a2 2 0 0 1 2 -2Z", "M21.5 11v2", "M6.5 12h4"],
    "lock": ["M6.5 11h11a1.5 1.5 0 0 1 1.5 1.5v6a1.5 1.5 0 0 1 -1.5 1.5h-11A1.5 1.5 0 0 1 5 18.5v-6A1.5 1.5 0 0 1 6.5 11Z",
             "M8 11V8a4 4 0 0 1 8 0v3"],
    "send": ["M4.5 12.5L19.5 5l-4 15l-3.5 -6.5Z", "M12 13.5l7.5 -8.5"],
    "contrast": ["M20.5 12a8.5 8.5 0 1 1 -17 0a8.5 8.5 0 1 1 17 0Z"],
    "sun": ["M16 12a4 4 0 1 1 -8 0a4 4 0 1 1 8 0Z", "M12 2.5v2", "M12 19.5v2", "M2.5 12h2", "M19.5 12h2",
            "M5.3 5.3l1.4 1.4", "M17.3 17.3l1.4 1.4", "M5.3 18.7l1.4 -1.4", "M17.3 6.7l1.4 -1.4"],
    "moon": ["M19.5 14.5A8 8 0 0 1 9.5 4.5a8 8 0 1 0 10 10Z"],
    "stop": ["M8 6h8a2 2 0 0 1 2 2v8a2 2 0 0 1 -2 2H8a2 2 0 0 1 -2 -2V8a2 2 0 0 1 2 -2Z"],
    # propostos (não existem em LumeIcons hoje)
    "link": ["M10 14a4 4 0 0 0 5.7 0l3 -3a4 4 0 0 0 -5.7 -5.7l-1 1", "M14 10a4 4 0 0 0 -5.7 0l-3 3a4 4 0 0 0 5.7 5.7l1 -1"],
    "info": ["M20.5 12a8.5 8.5 0 1 1 -17 0a8.5 8.5 0 1 1 17 0Z", "M12 11v5", "M12 7.9v0.1"],
    "phone": ["M8 3h8a2 2 0 0 1 2 2v14a2 2 0 0 1 -2 2H8a2 2 0 0 1 -2 -2V5a2 2 0 0 1 2 -2Z", "M11 18h2"],
}
FILLED = {"contrast": ["M12 3.5a8.5 8.5 0 0 1 0 17Z"]}


def icon(name: str, size: int = 20, cls: str = "") -> str:
    paths = "".join(f'<path d="{d}"/>' for d in ICONS[name])
    fills = "".join(f'<path d="{d}" fill="currentColor" stroke="none"/>' for d in FILLED.get(name, []))
    return (f'<svg class="ic {cls}" width="{size}" height="{size}" viewBox="0 0 24 24" fill="none" '
            f'stroke="currentColor" stroke-width="1.9" stroke-linecap="round" stroke-linejoin="round">{paths}{fills}</svg>')


def css(theme: str, dark: bool) -> str:
    c = PAL[f"{theme}{'Dark' if dark else 'Light'}"]
    vars_ = "\n".join(f"  --{k}: {v};" for k, v in c.items())
    return f""":root {{
{vars_}
}}
@font-face {{ font-family: Nunito; src: url('../../../../../app/src/main/res/font/nunito.ttf'); font-weight: 200 1000; }}
* {{ box-sizing: border-box; margin: 0; padding: 0; }}
html, body {{ background: var(--background); }}
body {{ font-family: Nunito, system-ui, sans-serif; color: var(--onBackground); -webkit-font-smoothing: antialiased; }}
.screen {{ position: relative; overflow: hidden; background: var(--background); display: flex; flex-direction: column; }}
.glow-a {{ position: absolute; width: 420px; height: 420px; right: -200px; top: -190px; border-radius: 50%;
  background: radial-gradient(circle, var(--glowA) 0%, transparent 68%); pointer-events: none; }}
.glow-b {{ position: absolute; width: 380px; height: 380px; left: -210px; bottom: -150px; border-radius: 50%;
  background: radial-gradient(circle, var(--glowB) 0%, transparent 68%); pointer-events: none; }}
.statusbar {{ height: 28px; padding: 0 20px; display: flex; align-items: center; justify-content: space-between;
  font: 700 12px/1 Nunito; color: var(--onBackground); opacity: .8; position: relative; }}
.topbar {{ display: flex; align-items: center; min-height: 56px; padding: 8px 18px 0 4px; position: relative; gap: 8px; }}
.iconbtn {{ width: 44px; height: 44px; border-radius: 50%; display: grid; place-items: center; color: var(--onBackground); }}
.title {{ font: 800 23px/28px Nunito; letter-spacing: -0.02em; flex: 1; }}
.kicker {{ font: 800 11px/15px Nunito; letter-spacing: .1em; text-transform: uppercase; color: var(--muted); }}
.content {{ position: relative; padding: 16px 18px 24px; display: flex; flex-direction: column; gap: 22px; flex: 1; }}
.section {{ display: flex; flex-direction: column; gap: 10px; }}
.slabel {{ font: 800 11px/15px Nunito; letter-spacing: .06em; text-transform: uppercase; color: var(--muted); padding-left: 4px; }}
.card {{ background: var(--surface); border: 1px solid var(--outline); border-radius: 26px; padding: 16px;
  box-shadow: 0 2px 8px var(--scrim); display: flex; flex-direction: column; gap: 16px; }}
.card.list {{ padding: 4px 0; gap: 0; }}
.card.selected {{ border: 1.5px solid var(--primary); }}
.h-title {{ font: 800 15px/20px Nunito; letter-spacing: -0.01em; }}
.h-small {{ font: 800 13.5px/18px Nunito; letter-spacing: -0.01em; }}
.body {{ font: 500 13.5px/20px Nunito; }}
.small {{ font: 500 12px/18px Nunito; }}
.muted {{ color: var(--muted); }}
.row {{ display: flex; align-items: center; gap: 12px; }}
.row.top {{ align-items: flex-start; }}
.grow {{ flex: 1; min-width: 0; }}
.tile {{ width: 38px; height: 38px; border-radius: 14px; display: grid; place-items: center; flex: none; }}
.t-primary {{ background: var(--primaryContainer); color: var(--onPrimaryContainer); }}
.t-secondary {{ background: var(--secondaryContainer); color: var(--onSecondaryContainer); }}
.t-tertiary {{ background: var(--tertiaryContainer); color: var(--onTertiaryContainer); }}
.t-success {{ background: var(--successContainer); color: var(--onSuccessContainer); }}
.t-warning {{ background: var(--warningContainer); color: var(--onWarningContainer); }}
.t-error {{ background: var(--errorContainer); color: var(--onErrorContainer); }}
.t-neutral {{ background: var(--surfaceContainer); color: var(--muted); }}
.d-primary {{ background: var(--primary); }} .d-secondary {{ background: var(--secondary); }} .d-tertiary {{ background: var(--tertiary); }}
.d-success {{ background: var(--success); }} .d-warning {{ background: var(--warning); }} .d-error {{ background: var(--error); }}
.d-neutral {{ background: var(--muted); }}
.badge {{ display: inline-flex; align-items: center; gap: 6px; padding: 4px 12px; border-radius: 999px;
  font: 800 12.5px/16px Nunito; white-space: nowrap; flex: none; }}
.badge .dot {{ width: 7px; height: 7px; border-radius: 50%; }}
.navrow {{ display: flex; align-items: center; gap: 12px; padding: 12px 16px; min-height: 68px; }}
.navrow + .navrow {{ border-top: 1px solid var(--outline); }}
.navbadge {{ margin-top: 6px; }}
.navrow .chev {{ color: var(--muted); flex: none; }}
.navrow.active {{ background: var(--primaryContainer); }}
.navrow.active .h-title {{ color: var(--onPrimaryContainer); }}
.summary {{ font: 500 12px/18px Nunito; color: var(--muted); margin-top: 2px; }}
.field-label {{ display: flex; align-items: center; gap: 8px; font: 800 12.5px/16px Nunito; color: var(--muted); margin-bottom: 6px; }}
.field-label span.l {{ flex: 1; }}
.field {{ min-height: 48px; border-radius: 18px; border: 1px solid var(--outlineStrong); background: var(--surface);
  padding: 11px 14px; font: 500 15px/22px Nunito; color: var(--onBackground); display: flex; align-items: center; }}
.field.ph {{ color: var(--muted); font: 500 13.5px/20px Nunito; }}
.field.err {{ border: 1.5px solid var(--error); }}
.field.focus {{ border: 1.5px solid var(--primary); }}
.field.multi {{ align-items: flex-start; min-height: 72px; }}
.supporting {{ font: 500 12px/18px Nunito; color: var(--muted); margin-top: 4px; }}
.supporting.err {{ color: var(--onErrorContainer); }}
.textaction {{ font: 800 14px/18px Nunito; padding: 12px 8px 4px; display: inline-block; }}
.switch {{ width: 52px; height: 32px; border-radius: 16px; background: var(--outlineStrong); position: relative; flex: none; }}
.switch::after {{ content: ""; position: absolute; width: 16px; height: 16px; border-radius: 50%; background: var(--surface); left: 8px; top: 8px; }}
.switch.on {{ background: var(--primary); }}
.switch.on::after {{ width: 24px; height: 24px; left: 24px; top: 4px; }}
.seg {{ display: flex; padding: 4px; border-radius: 999px; background: var(--surfaceContainer); }}
.seg > div {{ flex: 1; min-height: 48px; border-radius: 999px; display: flex; align-items: center; justify-content: center; gap: 6px;
  font: 800 14px/18px Nunito; color: var(--muted); }}
.seg > div.sel {{ background: var(--primaryContainer); color: var(--onPrimaryContainer); box-shadow: inset 0 0 0 1px var(--primary); }}
.notice {{ border-radius: 20px; padding: 12px 16px; display: flex; gap: 12px; align-items: flex-start; }}
.notice .h-small {{ margin-bottom: 4px; }}
.n-warning {{ background: var(--warningContainer); color: var(--onWarningContainer); box-shadow: inset 0 0 0 1px var(--warning); }}
.n-error {{ background: var(--errorContainer); color: var(--onErrorContainer); box-shadow: inset 0 0 0 1px var(--error); }}
.n-success {{ background: var(--successContainer); color: var(--onSuccessContainer); box-shadow: inset 0 0 0 1px var(--success); }}
.n-info {{ background: var(--primaryContainer); color: var(--onPrimaryContainer); box-shadow: inset 0 0 0 1px var(--primary); }}
.notice .act {{ font: 800 14px/18px Nunito; text-decoration: underline; white-space: nowrap; align-self: center; }}
.btn {{ min-height: 52px; border-radius: 999px; display: flex; align-items: center; justify-content: center; gap: 8px;
  padding: 8px 20px; font: 800 14px/18px Nunito; flex: 1; text-align: center; }}
.btn.compact {{ min-height: 48px; flex: none; align-self: flex-start; }}
.topbar .btn.compact {{ align-self: center; }}
.b-primary {{ background: var(--primary); color: var(--onPrimary); box-shadow: 0 4px 10px -4px var(--primary); }}
.b-soft {{ background: var(--surface); color: var(--onBackground); box-shadow: inset 0 0 0 1px var(--outlineStrong); }}
.b-warm {{ background: var(--primaryContainer); color: var(--onPrimaryContainer); }}
.b-disabled {{ opacity: .45; box-shadow: none; }}
.actions {{ display: flex; gap: 10px; }}
.divider {{ height: 1px; background: var(--outline); }}
.expand {{ display: flex; align-items: center; min-height: 48px; font: 800 13.5px/18px Nunito; color: var(--muted); }}
.expand .ic {{ margin-left: auto; }}
.expand.open .ic {{ transform: rotate(180deg); }}
.opt {{ display: flex; align-items: center; gap: 8px; min-height: 48px; padding: 10px 16px; border-radius: 18px; border: 1px solid var(--outline); }}
.opt.sel {{ border: 1.5px solid var(--primary); }}
.opt .ic {{ color: var(--primary); }}
.opts {{ display: flex; flex-direction: column; gap: 8px; }}
.note {{ display: flex; gap: 12px; align-items: flex-start; padding: 0 4px; font: 500 12px/18px Nunito; color: var(--muted); }}
.note .ic {{ color: var(--primary); flex: none; }}
.savebar {{ position: relative; background: var(--surfaceRaised); border-top: 1px solid var(--outline); padding: 12px 18px 18px;
  display: flex; flex-direction: column; gap: 10px; box-shadow: 0 -6px 16px -10px var(--scrim); }}
.savebar .hint {{ font: 500 12px/18px Nunito; color: var(--muted); display: flex; align-items: center; gap: 8px; }}
.savebar .hint .dot {{ width: 7px; height: 7px; border-radius: 50%; background: var(--tertiary); }}
.proposed {{ border-style: dashed !important; }}
.tag-new {{ font: 800 10px/14px Nunito; letter-spacing: .06em; text-transform: uppercase; color: var(--tertiary); }}
.themes {{ display: grid; grid-template-columns: 1fr 1fr; gap: 10px; }}
.themecard {{ border: 1px solid var(--outline); border-radius: 20px; background: var(--surface); padding: 8px; display: flex; flex-direction: column; gap: 8px; }}
.themecard.sel {{ border: 1.5px solid var(--primary); }}
.swatch {{ height: 64px; border-radius: 14px; position: relative; overflow: hidden; }}
.swatch .orb {{ position: absolute; width: 28px; height: 28px; border-radius: 50%; left: 12px; top: 18px; }}
.dots {{ display: flex; gap: 5px; }} .dots i {{ width: 12px; height: 12px; border-radius: 50%; display: block; }}
.orbmini {{ width: 40px; height: 40px; border-radius: 50%; flex: none; }}
.tabs {{ display: flex; gap: 6px; overflow: hidden; padding: 4px; border-radius: 999px; background: var(--surfaceContainer); }}
.tabs > div {{ flex: none; min-height: 44px; padding: 0 14px; border-radius: 999px; display: flex; align-items: center; font: 800 14px/18px Nunito; color: var(--muted); }}
.tabs > div.sel {{ background: var(--primaryContainer); color: var(--onPrimaryContainer); box-shadow: inset 0 0 0 1px var(--primary); }}
.panes {{ display: flex; flex: 1; position: relative; min-height: 0; overflow: hidden; }}
.panes .content {{ flex: 1; min-height: 0; overflow: hidden; }}
.pane-list {{ border-right: 1px solid var(--outline); display: flex; flex-direction: column; }}
.pane-detail {{ flex: 1; display: flex; flex-direction: column; min-width: 0; }}
.pane-detail .inner {{ max-width: 560px; width: 100%; }}
"""


# --------------------------------------------------------------------------------------------
# Componentes (espelham os do DS Lume)
# --------------------------------------------------------------------------------------------

def tile(ic: str, tone: str) -> str:
    return f'<div class="tile t-{tone}">{icon(ic, 18)}</div>'


def badge(text: str, tone: str = "neutral", dot: bool = False) -> str:
    d = f'<span class="dot d-{tone}"></span>' if dot else ""
    return f'<span class="badge t-{tone}">{d}{text}</span>'


def navrow(ic: str, tone: str, title: str, summary: str, right: str = "", active: bool = False, extra_cls: str = "") -> str:
    a = " active" if active else ""
    r = f'<div class="navbadge">{right}</div>' if right else ""
    return (f'<div class="navrow{a} {extra_cls}">{tile(ic, tone)}<div class="grow"><div class="h-title">{title}</div>'
            f'<div class="summary">{summary}</div>{r}</div><span class="chev">{icon("chevron", 20)}</span></div>')


def card(inner: str, cls: str = "") -> str:
    return f'<div class="card {cls}">{inner}</div>'


def section(label: str, inner: str) -> str:
    return f'<div class="section"><div class="slabel">{label}</div>{inner}</div>'


def field(label: str, value: str = "", placeholder: str = "", supporting: str = "", error: bool = False,
          trailing: str = "", multi: bool = False, focus: bool = False, after: str = "") -> str:
    cls = "field" + (" ph" if not value else "") + (" err" if error else "") + (" multi" if multi else "") + (" focus" if focus else "")
    sup = f'<div class="supporting{" err" if error else ""}">{supporting}</div>' if supporting else ""
    return (f'<div><div class="field-label"><span class="l">{label}</span>{trailing}</div>'
            f'<div class="{cls}">{value or placeholder}</div>{sup}{after}</div>')


def switchrow(ic: str, tone: str, title: str, desc: str, on: bool) -> str:
    return (f'<div class="row">{tile(ic, tone)}<div class="grow"><div class="h-title">{title}</div>'
            f'<div class="summary">{desc}</div></div><div class="switch{" on" if on else ""}"></div></div>')


def seg(options: list[tuple[str, str | None]], sel: int) -> str:
    items = "".join(
        f'<div class="{"sel" if i == sel else ""}">{icon(ic, 18) if ic else ""}{label}</div>'
        for i, (label, ic) in enumerate(options))
    return f'<div class="seg">{items}</div>'


def notice(text: str, tone: str, title: str = "", act: str = "") -> str:
    ic = {"warning": "warning", "error": "warning", "success": "check", "info": "sparkle"}[tone]
    t = f'<div class="h-small">{title}</div>' if title else ""
    a = f'<span class="act">{act}</span>' if act else ""
    return f'<div class="notice n-{tone}">{icon(ic, 18)}<div class="grow">{t}<div class="small">{text}</div></div>{a}</div>'


def btn(text: str, variant: str = "primary", ic: str | None = None, compact: bool = False, disabled: bool = False) -> str:
    cls = f"btn b-{variant}" + (" compact" if compact else "") + (" b-disabled" if disabled else "")
    return f'<div class="{cls}">{icon(ic, 18) if ic else ""}{text}</div>'


def actions(*buttons: str) -> str:
    return f'<div class="actions">{"".join(buttons)}</div>'


def expand(title: str, open_: bool = False, inner: str = "") -> str:
    body = inner if open_ else ""
    return f'<div><div class="expand{" open" if open_ else ""}">{title}{icon("expand", 20)}</div>{body}</div>'


def opts(items: list[tuple[str, str]], sel: int) -> str:
    rows = "".join(
        f'<div class="opt{" sel" if i == sel else ""}"><div class="grow"><div class="h-small">{t}</div>'
        f'{f"<div class=summary>{d}</div>" if d else ""}</div>{icon("check", 20) if i == sel else ""}</div>'
        for i, (t, d) in enumerate(items))
    return f'<div class="opts">{rows}</div>'


def note(text: str, ic: str = "sparkle") -> str:
    return f'<div class="note">{icon(ic, 18)}<div>{text}</div></div>'


def topbar(title: str, kicker: str = "") -> str:
    k = f'<div class="kicker">{kicker}</div>' if kicker else ""
    return f'<div class="topbar"><div class="iconbtn">{icon("back", 22)}</div><div class="title">{title}</div>{k}</div>'


def savebar(*buttons: str, hint: str = "") -> str:
    h = f'<div class="hint"><span class="dot"></span>{hint}</div>' if hint else ""
    return f'<div class="savebar">{h}{actions(*buttons)}</div>'


def page(title: str, theme: str, dark: bool, body: str, width: int = 360, fixed_height: bool = False) -> str:
    fixed = "height:100vh" if fixed_height else ""
    return f"""<!doctype html><html lang="pt-BR"><head><meta charset="utf-8"><title>{title}</title>
<style>{css(theme, dark)}</style></head><body><div class="screen" style="width:{width}px;min-height:100vh;{fixed}">
<div class="glow-a"></div><div class="glow-b"></div>
<div class="statusbar"><span>9:41</span><span>● ▲ ▮</span></div>
{body}</div></body></html>"""


def theme_label(theme: str, dark: bool) -> str:
    return f"{THEME_NAMES[theme]} {'escuro' if dark else 'claro'}"


# --------------------------------------------------------------------------------------------
# Telas
# --------------------------------------------------------------------------------------------

def hub_rows(state: str, active: str | None = None) -> str:
    """Linhas do hub. state: ok | first-run | dirty | all-ok."""
    if state == "first-run":
        con = navrow("link", "primary", "Conexão", "Servidor LiteLLM, modelo e chave",
                     badge("Configurar", "warning", dot=True), active == "conexao")
    else:
        con = navrow("link", "primary", "Conexão", "litellm.casa.lan · modelo medio",
                     badge("Chave salva", "success", dot=True), active == "conexao")
    voz_summary = "Fala: LiteLLM, estilo Lume · Transcrição: no aparelho"
    voz_right = badge("Não salvo", "tertiary", dot=True) if state == "dirty" else ""
    voz = navrow("mic", "secondary", "Voz", voz_summary, voz_right, active == "voz")
    ag = navrow("sparkle", "primary", "Agente", "Ferramentas ligadas · busca na web · perfil único", "", active == "agente")
    if state in ("ok", "dirty"):
        sis = navrow("phone", "tertiary", "Sistema e permissões", "Assistente padrão ativo · bateria otimizada",
                     badge("1 aviso", "warning", dot=True), active == "sistema")
    else:
        sis = navrow("phone", "tertiary", "Sistema e permissões", "Assistente padrão, escuta com tela apagada, painel",
                     badge("Tudo certo", "success", dot=True) if state == "all-ok" else badge("2 avisos", "warning", dot=True),
                     active == "sistema")
    apa = navrow("contrast", "secondary", "Aparência", "Tema e modo claro/escuro", "", active == "aparencia")
    sobre = navrow("info", "neutral", "Sobre o Lume", "Versão, licenças e privacidade", '<span class="tag-new">a decidir</span>',
                   active == "sobre")
    return (section("Assistente", card(con + voz + ag, "list"))
            + section("Celular e app", card(sis + apa, "list"))
            + section("Sobre", card(sobre, "list proposed")))


def screen_hub(theme: str, dark: bool, state: str) -> str:
    banner = ""
    if state == "first-run":
        banner = notice("Sem a Conexão o Lume não consegue responder. Leva um minuto.", "warning",
                        "Configure a Conexão primeiro", "Configurar")
    body = topbar("Configurações", "Ajustes") + f'<div class="content">{banner}{hub_rows(state)}' + \
        note("Cada página salva o que é dela. Aparência vale na hora.") + "</div>"
    return page("Hub", theme, dark, body)


def conexao_content(error: bool) -> str:
    if error:
        url = field("URL base", "http://192.168.0.10:4000", error=True,
                    supporting="HTTP sem criptografia não é permitido. Use uma URL https://.")
        fb = notice("Sem resposta do servidor. Ele está na sua rede local e o Android 17 exige a permissão “Dispositivos próximos / Rede local”.",
                    "error", "Não foi possível conectar", "Abrir ajustes")
        key = field("API key", "", "••••••••", "Opcional. Deixe em branco se o endpoint não exigir chave.")
    else:
        url = field("URL base", "https://litellm.casa.lan")
        fb = notice("Tudo certo: conexão OK (“ok”)", "success")
        key = field("API key", "", "Deixe em branco para manter",
                    "Chave criptografada no aparelho. Deixe em branco para manter.",
                    trailing=badge("Salva", "success"),
                    after='<span class="textaction" style="color:var(--error)">Remover chave salva</span>')
    model = field("Modelo", "medio", supporting="Com as ferramentas do Agente ligadas, vale com o celular desbloqueado.")
    servidor = card(f'<div class="h-title">Servidor LiteLLM</div>{url}{model}{key}')
    avancado = card(expand("Avançado · prompt do sistema", True,
                           field("Prompt do sistema", "", "Instruções extras (o app já pede respostas em português, texto simples…)",
                                 multi=True, trailing='<span class="small muted">Opcional</span>')))
    usado = note("Esta conexão também serve a Voz e a Transcrição no LiteLLM e o Agente.", "link")
    return (f'<div class="small muted" style="padding:0 4px">Servidor usado pela conversa, pela voz e pela transcrição LiteLLM.</div>'
            f'{servidor}{fb}{avancado}{usado}')


def screen_conexao(theme: str, dark: bool, error: bool) -> str:
    body = topbar("Conexão", "Configurações") + f'<div class="content" style="gap:16px">{conexao_content(error)}</div>' + \
        savebar(btn("Salvar"), btn("Testar conexão", "soft"), hint="Alterações não salvas" if error else "")
    return page("Conexão", theme, dark, body)


def voz_content(remote_stt: bool) -> str:
    fala = card(
        '<div class="row"><div class="h-title grow">Voz do assistente</div>' + badge("Nuvem", "secondary", dot=True) + "</div>"
        + seg([("No aparelho", None), ("LiteLLM", None)], 1)
        + notice("A voz é gerada no LiteLLM, com a URL e a chave da Conexão, com custo por uso. Se falhar, volta para a voz do aparelho.",
                 "warning", "O texto das respostas sai do aparelho")
        + '<div class="h-title">Estilo do Lume</div>'
        + opts([("Lume", "Calmo, caloroso e próximo, em ritmo moderado (voz marin)."),
                ("Suave", "Mais lento e baixo, sereno (voz sage)."),
                ("Animado", "Mais alegre e um pouco mais ágil (voz coral).")], 0)
        + '<div class="divider"></div>'
        + expand("Avançado · voz, tom e modelo", False)
        + btn("Ouvir amostra", "soft", "headphones", compact=True))
    if remote_stt:
        stt_body = (seg([("No aparelho", "lock"), ("LiteLLM", "sparkle")], 1)
                    + notice("Cada comando vai para o LiteLLM (mesma URL e chave da Conexão). Se o servidor falhar, a transcrição do aparelho é usada.",
                             "warning", "O áudio sai do celular")
                    + field("Modelo de transcrição", "", "openai/gpt-transcribe", "Vazio usa o padrão: openai/gpt-transcribe")
                    + btn("Testar transcrição", "soft", compact=True))
    else:
        stt_body = (seg([("No aparelho", "lock"), ("LiteLLM", "sparkle")], 0)
                    + '<div class="small muted">Whisper no celular: privado e funciona sem internet, mas erra mais com voz real e sotaque.</div>')
    stt = card('<div class="h-title">Onde a fala é transcrita</div>' + stt_body)
    return section("Voz do Lume · respostas", fala) + section("Transcrição · o que você diz", stt)


def screen_voz(theme: str, dark: bool, remote_stt: bool) -> str:
    body = topbar("Voz", "Configurações") + f'<div class="content">{voz_content(remote_stt)}</div>' + \
        savebar(btn("Salvar"), hint="Alterações não salvas" if remote_stt else "")
    return page("Voz", theme, dark, body)


def agente_content() -> str:
    tools = card(
        '<div class="h-title">Ferramentas do agente</div>'
        + switchrow("sparkle", "primary", "Usar ferramentas", "Consultar a casa (Home Assistant) e buscar na web durante a conversa.", True)
        + '<div class="small muted">Desbloqueado, o agente consulta e controla a casa; ações sensíveis pedem um “sim” por voz. Bloqueado, só consulta.</div>'
        + switchrow("send", "secondary", "Busca na web", "Pesquisa do LiteLLM para notícias e fatos atuais.", True)
        + switchrow("lock", "secondary", "Ações simples com o celular bloqueado",
                    "Luzes, clima, mídia e aspirador sem desbloquear. Sensíveis continuam pedindo desbloqueio.", False))
    modelos = card(
        '<div class="h-title">Modelos e servidores</div>'
        + field("Modelo com o celular bloqueado", "leve", supporting="Desbloqueado, vale o modelo da Conexão (medio).",
                after='<span class="textaction" style="color:var(--primary)">Abrir Conexão</span>')
        + field("Servidores MCP", "ha", supporting="Nomes dos servidores no LiteLLM, separados por vírgula. Vazio: sem Home Assistant."))
    avancado = card(navrow("lock", "tertiary", "Perfis separados", "Desligado · uma chave para os dois estados"), "list")
    return tools + modelos + section("Avançado", avancado)


def screen_agente(theme: str, dark: bool) -> str:
    body = topbar("Agente", "Configurações") + f'<div class="content" style="gap:16px">{agente_content()}</div>' + savebar(btn("Salvar"))
    return page("Agente", theme, dark, body)


def perfis_content() -> str:
    head = card(switchrow("lock", "tertiary", "Perfis separados para bloqueado e desbloqueado",
                          "Avançado: cada estado do celular usa a própria chave.", True)
                + '<div class="small muted">Simples: uma chave; o app protege o modo bloqueado. Avançado: o servidor também restringe o modo bloqueado; exige duas chaves configuradas no LiteLLM.</div>')
    locked = card('<div class="h-title">Perfil bloqueado</div>'
                  + field("Modelo", "leve")
                  + field("Chave do perfil", "", "Deixe em branco para manter", "Chave criptografada no aparelho. Deixe em branco para manter.",
                          trailing=badge("Salva", "success"),
                          after='<span class="textaction" style="color:var(--error)">Remover chave salva</span>')
                  + field("Servidores MCP", "ha_leitura"))
    unlocked = card('<div class="h-title">Perfil desbloqueado</div>'
                    + field("Modelo", "medio")
                    + field("Chave do perfil", "", "Vazio: usa a chave da Conexão")
                    + field("Servidores MCP", "ha"))
    return head + locked + unlocked


def screen_perfis(theme: str, dark: bool) -> str:
    body = topbar("Perfis separados", "Agente") + f'<div class="content" style="gap:16px">{perfis_content()}</div>' + \
        savebar(btn("Salvar"), hint="Salva o Agente inteiro (esta página e a anterior)")
    return page("Perfis", theme, dark, body)


def sistema_content(battery_ok: bool, default_ok: bool = True) -> str:
    role = card('<div class="row top">' + tile("sparkle", "primary")
                + '<div class="grow"><div class="row"><div class="h-title grow">Assistente padrão do Android</div>'
                + (badge("Ativo", "success", dot=True) if default_ok else badge("Inativo", "neutral", dot=True)) + '</div>'
                + '<div class="small muted" style="margin-top:4px">'
                + ("Abre pelo botão ou gesto de assistente e já escuta o pedido, mesmo com a tela bloqueada."
                   if default_ok else "Escolha “Lume” em Assistente digital para abrir pelo botão ou gesto de assistente.")
                + '</div></div></div>' + ("" if default_ok else btn("Escolher assistente digital", "warm", compact=True)))
    escuta = card('<div class="row top">' + tile("headphones", "secondary")
                  + '<div class="grow"><div class="h-title">Escuta com a tela apagada</div>'
                  + '<div class="small muted" style="margin-top:4px">Para o “Sempre ouvindo” da tela principal não ser suspenso.</div></div></div>'
                  + (notice("O sistema não deve suspender a escuta com a tela apagada.", "success", "Bateria sem restrição") if battery_ok
                     else notice("Pode suspender a escuta com a tela apagada.", "warning", "Bateria otimizada"))
                  + ("" if battery_ok else btn("Permitir sem restrição", "warm", compact=True))
                  + btn("Abrir ajustes de bateria", "soft", compact=True)
                  + '<div class="divider"></div>' + expand("Passos para Samsung (One UI)"))
    painel = card(expand("Abrir o painel sem ser o assistente padrão", not default_ok,
                         '<div class="small muted" style="margin-bottom:12px">Sem o assistente padrão, o painel da wake word usa uma notificação em tela cheia.</div>'
                         + '<div class="row"><div class="h-small grow">Notificações em tela cheia</div>' + badge("Permitido", "success", dot=True) + '</div>'
                         + '<div class="divider" style="margin:12px 0"></div>'
                         + '<div class="row"><div class="h-small grow">Aparecer sobre outros apps</div>' + badge("Não se aplica", "neutral", dot=True) + '</div>'))
    return (section("Assistente", role) + section("Escuta", escuta) + section("Alternativas", painel)
            + note("Sem “Salvar”: cada item abre o ajuste do Android e o estado é relido ao voltar.", "phone"))


def screen_sistema(theme: str, dark: bool, battery_ok: bool, default_ok: bool = True) -> str:
    body = topbar("Sistema e permissões", "") + f'<div class="content">{sistema_content(battery_ok, default_ok)}</div>'
    return page("Sistema", theme, dark, body)


def theme_card(t: str, sel: bool, dark: bool) -> str:
    c = PAL[f"{t}{'Dark' if dark else 'Light'}"]
    orb = f"background: radial-gradient(circle at 35% 35%, {c['primaryContainer']}, {c['primary']});"
    return (f'<div class="themecard{" sel" if sel else ""}"><div class="swatch" style="background:{c["background"]}">'
            f'<div class="orb" style="{orb}"></div></div><div class="row" style="gap:8px"><div class="h-small grow">{THEME_NAMES[t]}</div>'
            f'{icon("check", 18) if sel else ""}</div><div class="dots"><i style="background:{c["primary"]}"></i>'
            f'<i style="background:{c["secondary"]}"></i><i style="background:{c["tertiary"]}"></i></div></div>')


def screen_aparencia(theme: str, dark: bool) -> str:
    modo = card('<div class="h-title">Modo</div>' + seg([("Sistema", "contrast"), ("Claro", "sun"), ("Escuro", "moon")], 0)
                + '<div class="small muted">Segue o claro/escuro do Android. Agora: <b>escuro</b>.</div>')
    temas = card('<div class="row"><div class="h-title grow">Escolha um tema</div>' + badge("4 temas") + '</div>'
                 + '<div class="themes">' + "".join(theme_card(t, t == theme, dark) for t in THEME_NAMES) + '</div>'
                 + '<div class="small muted">O tema muda fundo, botões, orbe e painel do assistente.</div>')
    body = topbar("Aparência", "Configurações") + f'<div class="content">{section("Modo", modo)}{section("Tema", temas)}' + \
        note("As mudanças de aparência valem na hora e ficam salvas no aparelho.") + "</div>"
    return page("Aparência", theme, dark, body)


def screen_two_pane(theme: str, dark: bool, width: int, detail: str, compact_height: bool) -> str:
    content = {"voz": voz_content(False), "agente": agente_content(), "conexao": conexao_content(False)}[detail]
    title = {"voz": "Voz", "agente": "Agente", "conexao": "Conexão"}[detail]
    list_w = 300 if compact_height else 360
    lst = (f'<div class="pane-list" style="width:{list_w}px">' + topbar("Configurações", "")
           + f'<div class="content">{hub_rows("ok", detail)}</div></div>')
    if compact_height:
        # Altura compacta (< 480 dp): Salvar sobe para a barra do título, sem rodapé fixo.
        det = (f'<div class="pane-detail"><div class="topbar" style="padding-left:18px"><div class="title">{title}</div>'
               f'<div class="badge t-tertiary"><span class="dot d-tertiary"></span>Não salvo</div>'
               f'{btn("Salvar", compact=True)}</div>'
               f'<div class="content inner" style="gap:16px">{content}</div></div>')
    else:
        det = (f'<div class="pane-detail"><div class="topbar" style="padding-left:18px"><div class="title">{title}</div></div>'
               f'<div class="content inner" style="gap:16px">{content}</div>'
               f'<div class="savebar"><div class="actions" style="max-width:560px">{btn("Salvar")}</div></div></div>')
    body = f'<div class="panes">{lst}{det}</div>'
    return page("Duas colunas", theme, dark, body, width, fixed_height=True)


def screen_alt_accordion(theme: str, dark: bool) -> str:
    def acc(ic, tone, title, summary, open_=False, inner=""):
        head = (f'<div class="row">{tile(ic, tone)}<div class="grow"><div class="h-title">{title}</div><div class="summary">{summary}</div></div>'
                f'<span class="muted" style="{"transform:rotate(180deg)" if open_ else ""}">{icon("expand", 20)}</span></div>')
        return card(head + (inner if open_ else ""))
    inner = (field("URL base", "https://litellm.casa.lan") + field("Modelo", "medio")
             + field("API key", "", "Deixe em branco para manter", trailing=badge("Salva", "success"))
             + actions(btn("Salvar"), btn("Testar conexão", "soft")))
    body = topbar("Configurações", "Opção B") + '<div class="content" style="gap:10px">' + \
        acc("link", "primary", "Conexão", "litellm.casa.lan · medio", True, inner) + \
        acc("mic", "secondary", "Voz", "Fala: LiteLLM · Transcrição: no aparelho") + \
        acc("sparkle", "primary", "Agente", "Ferramentas ligadas · perfil único") + \
        acc("phone", "tertiary", "Sistema e permissões", "1 aviso: bateria otimizada") + \
        acc("contrast", "secondary", "Aparência", "Creme · seguir o sistema") + "</div>"
    return page("Opção B", theme, dark, body)


def screen_alt_tabs(theme: str, dark: bool) -> str:
    tabs = '<div class="tabs"><div class="sel">Conexão</div><div>Voz</div><div>Agente</div><div>Sistema</div><div>Aparê…</div></div>'
    body = topbar("Configurações", "Opção C") + f'<div class="content" style="gap:16px">{tabs}{conexao_content(False)}</div>'
    return page("Opção C", theme, dark, body)


# (arquivo, função, largura, altura, legenda)
SCREENS = [
    ("hub-creme-claro", lambda: screen_hub("Creme", False, "ok"), 360, 980, "Hub · estado normal (1 aviso no Sistema)"),
    ("hub-mare-escuro", lambda: screen_hub("Mare", True, "first-run"), 360, 980, "Hub · primeira vez (Conexão a configurar)"),
    ("hub-lavanda-claro", lambda: screen_hub("Lavanda", False, "dirty"), 360, 980, "Hub · Voz com alterações não salvas"),
    ("hub-floresta-escuro", lambda: screen_hub("Floresta", True, "all-ok"), 360, 980, "Hub · tudo certo"),
    ("conexao-creme-claro", lambda: screen_conexao("Creme", False, False), 360, 1130, "Conexão · teste OK, chave salva"),
    ("conexao-mare-escuro", lambda: screen_conexao("Mare", True, True), 360, 1170, "Conexão · erros (HTTP e rede local)"),
    ("voz-creme-claro", lambda: screen_voz("Creme", False, False), 360, 1180, "Voz · fala LiteLLM, transcrição no aparelho"),
    ("voz-mare-escuro", lambda: screen_voz("Mare", True, True), 360, 1420, "Voz · fala e transcrição no LiteLLM"),
    ("agente-creme-claro", lambda: screen_agente("Creme", False), 360, 1080, "Agente · padrão"),
    ("agente-mare-escuro", lambda: screen_agente("Mare", True), 360, 1080, "Agente · padrão"),
    ("agente-perfis-creme-claro", lambda: screen_perfis("Creme", False), 360, 1260, "Agente › Perfis separados"),
    ("sistema-creme-claro", lambda: screen_sistema("Creme", False, False), 360, 1020, "Sistema · bateria otimizada"),
    ("sistema-mare-escuro", lambda: screen_sistema("Mare", True, True, default_ok=False), 360, 1180, "Sistema · sem assistente padrão"),
    ("aparencia-mare-escuro", lambda: screen_aparencia("Mare", True), 360, 800, "Aparência (conteúdo de hoje, em página própria)"),
    ("duas-colunas-tablet-creme-claro", lambda: screen_two_pane("Creme", False, 1280, "agente", False), 1280, 800, "Tablet · lista + detalhe (Agente)"),
    ("duas-colunas-paisagem-mare-escuro", lambda: screen_two_pane("Mare", True, 800, "voz", True), 800, 360, "Celular deitado · lista + detalhe (Voz)"),
    ("opcao-b-sanfona-creme-claro", lambda: screen_alt_accordion("Creme", False), 360, 800, "Opção B · página única em sanfona"),
    ("opcao-c-abas-creme-claro", lambda: screen_alt_tabs("Creme", False), 360, 800, "Opção C · abas"),
]


def main() -> None:
    HTML.mkdir(exist_ok=True)
    render = "--render" in sys.argv
    for name, fn, w, h, _ in SCREENS:
        path = HTML / f"{name}.html"
        path.write_text(fn())
        if not render:
            continue
        png = HERE / f"{name}.png"
        subprocess.run([CHROME, "--headless=new", "--disable-gpu", "--hide-scrollbars", "--allow-file-access-from-files",
                        f"--window-size={w},{h}", "--force-device-scale-factor=2", f"--screenshot={png}", path.as_uri()],
                       check=True, capture_output=True)
        subprocess.run(["cwebp", "-quiet", "-q", "82", str(png), "-o", str(HERE / f"{name}.webp")], check=True)
        png.unlink()
        print(name)


if __name__ == "__main__":
    if not shutil.which("cwebp"):
        sys.exit("cwebp não encontrado")
    main()
