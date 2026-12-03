"""Puntaje de Responsabilidad del BFI-2-S a partir de una respuesta del formulario de Tally.

El formulario tiene el código de participante y tres matrices de 10 frases (1 a 30), con columnas de
"Muy en desacuerdo" (1) a "Muy de acuerdo" (5). En la versión en español del BFI-2-S la
Responsabilidad son los ítems 4, 9, 11, 17R, 23R y 25R; los invertidos valen 6 − respuesta.
"""
import base64
import hashlib
import hmac
import json

ITEMS = (4, 9, 11, 17, 23, 25)
INVERTIDOS = {17, 23, 25}
ESCALA = {"muy en desacuerdo": 1, "algo en desacuerdo": 2, "neutral, sin opinión": 3, "neutral": 3,
          "algo de acuerdo": 4, "muy de acuerdo": 5}


def _firma(datos: bytes, secreto: str) -> str:
    return base64.b64encode(hmac.new(secreto.encode(), datos, hashlib.sha256).digest()).decode()


def firma_valida(cuerpo: bytes, firma: str, secreto: str) -> bool:
    """Tally firma cada envío con HMAC-SHA256 en base64 (cabecera Tally-Signature). Su ejemplo firma el
    JSON compacto (JSON.stringify), así que se acepta el cuerpo tal cual o re-serializado de esa forma."""
    candidatos = [cuerpo]
    try:
        candidatos.append(json.dumps(json.loads(cuerpo), separators=(",", ":"), ensure_ascii=False).encode())
    except ValueError:
        pass
    return any(hmac.compare_digest(_firma(c, secreto), firma or "") for c in candidatos)


def _valor(celda, columnas):
    """Una celda de la matriz trae el id de la columna elegida (o su texto); se pasa a 1..5."""
    if isinstance(celda, list):
        celda = celda[0] if celda else None
    texto = columnas.get(celda, celda)
    return ESCALA.get(str(texto).strip().lower()) if texto is not None else None


def puntaje(evento: dict):
    """Devuelve (código de participante, puntaje) o lanza ValueError si la respuesta está incompleta."""
    campos = (evento.get("data") or {}).get("fields") or []
    codigo = next((str(c.get("value") or "").strip() for c in campos if c.get("type") == "INPUT_TEXT"), "")
    if not codigo:
        raise ValueError("La respuesta no trae código de participante")
    respuestas = []
    for c in campos:
        if c.get("type") != "MATRIX":
            continue
        valor = c.get("value") or {}
        columnas = {col.get("id"): col.get("text") for col in c.get("columns") or []}
        filas = [f.get("id") for f in c.get("rows") or []] or list(valor)
        respuestas += [_valor(valor.get(f), columnas) for f in filas]
    if len(respuestas) < max(ITEMS):
        raise ValueError(f"Se esperaban 30 frases y llegaron {len(respuestas)}")
    total = 0
    for i in ITEMS:
        r = respuestas[i - 1]
        if r is None:
            raise ValueError(f"Falta la frase {i}")
        total += 6 - r if i in INVERTIDOS else r
    return codigo, round(total / len(ITEMS), 2)
