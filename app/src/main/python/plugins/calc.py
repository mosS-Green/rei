ID = "calc"
NAME = "Calculator"
VERSION = "1.0.0"
AUTHOR = "Rei"
DESCRIPTION = "Inline calculator triggered by ending with = (no $ needed)."
ENABLED = True
COMMANDS = ["calc"]

import ast
import math
import operator
import re

import sdk
from sdk.errors import SdkError

s = sdk.app.session("*")

_OPS = {
    ast.Add: operator.add,
    ast.Sub: operator.sub,
    ast.Mult: operator.mul,
    ast.Div: operator.truediv,
    ast.FloorDiv: operator.floordiv,
    ast.Mod: operator.mod,
    ast.Pow: operator.pow,
}
_UNARY = {
    ast.UAdd: operator.pos,
    ast.USub: operator.neg,
}
_FUNCS = {
    "sqrt": math.sqrt,
    "abs": abs,
    "round": round,
    "sin": math.sin,
    "cos": math.cos,
    "tan": math.tan,
    "log": math.log,
    "log10": math.log10,
    "floor": math.floor,
    "ceil": math.ceil,
}
_CONSTS = {
    "pi": math.pi,
    "e": math.e,
}
_HAS_OP_RE = re.compile(r"[+\-*/%^]|sqrt|abs|round|sin|cos|tan|log|floor|ceil")


def _eval_node(node: ast.AST) -> float:
    if isinstance(node, ast.Expression):
        return _eval_node(node.body)
    if isinstance(node, ast.Constant) and isinstance(node.value, (int, float)) and not isinstance(node.value, bool):
        return float(node.value)
    if isinstance(node, ast.Name) and node.id in _CONSTS:
        return _CONSTS[node.id]
    if isinstance(node, ast.UnaryOp) and type(node.op) in _UNARY:
        return _UNARY[type(node.op)](_eval_node(node.operand))
    if isinstance(node, ast.BinOp) and type(node.op) in _OPS:
        if isinstance(node.op, ast.Pow):
            right = _eval_node(node.right)
            if abs(right) > 1000:
                raise ValueError("Exponent too large")
            return _OPS[type(node.op)](_eval_node(node.left), right)
        return _OPS[type(node.op)](_eval_node(node.left), _eval_node(node.right))
    if isinstance(node, ast.Call) and isinstance(node.func, ast.Name) and node.func.id in _FUNCS:
        args = [_eval_node(a) for a in node.args]
        return float(_FUNCS[node.func.id](*args))
    raise ValueError("Unsupported expression")


def _format_number(val: float) -> str:
    if math.isnan(val) or math.isinf(val):
        raise ValueError("Invalid result")
    if abs(val - round(val)) < 1e-12:
        return str(int(round(val)))
    return f"{val:.10g}"


@s.cmd(
    "calc",
    match="end",
    suffix="=",
    pattern=r"([0-9(][0-9a-zA-Z\s+\-*/%^().,]*[0-9)%])\s*=$",
    auto_clear=False,
)
def calculate(ctx):
    expr = (ctx.message.input or "").strip()
    if not expr or not _HAS_OP_RE.search(expr):
        return
    normalized = expr.replace("^", "**")
    normalized = re.sub(r"(\d+(?:\.\d+)?)%", r"(\1/100)", normalized)
    try:
        tree = ast.parse(normalized, mode="eval")
        value = _eval_node(tree)
        out = _format_number(value)
    except Exception:
        return

    replacement = f"{(ctx.before or '')}{out}"
    try:
        ctx.set_text(replacement)
    except SdkError:
        pass
