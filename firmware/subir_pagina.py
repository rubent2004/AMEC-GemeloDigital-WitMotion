"""Sube la página web (carpeta AMEC_WitMotion/data) al ESP32 por Wi-Fi.

No hace falta recompilar ni conectar el cable: el ESP32 guarda la página en su
memoria flash (LittleFS) y la sirve en http://<IP del ESP32>/

Antes de subir, EMPAQUETA y COMPRIME: mete estilo.css y app.js dentro de
index.html y lo comprime con gzip (index.html.gz, ~4 veces más chico). Así el
navegador hace UNA sola petición: el ESP32 tiene poca RAM libre con Bluetooth
y Wi-Fi a la vez, y varias descargas en paralelo la agotaban.

Uso:
    python subir_pagina.py                      (busca el ESP32 en la red)
    python subir_pagina.py 192.168.1.113        (si ya sabe la IP)
    python subir_pagina.py 192.168.1.113 --sin-empaquetar   (sube los archivos tal cual)

Solo usa la biblioteca estándar de Python.
"""
import gzip
import json
import pathlib
import re
import socket
import sys
import urllib.parse
import urllib.request
import uuid

CLAVE = "amec2026"  # la misma que CLAVE_SUBIDA en el sketch (cámbiela en local si lo desea)
CARPETA = pathlib.Path(__file__).resolve().parent / "AMEC_WitMotion" / "data"
NOMBRE_EN_RED = "amec"  # el mismo que NOMBRE_EN_RED en el sketch
PUERTO_ESP32 = 5006     # PUERTO_LOCAL_UDP en el sketch


def buscar_esp32(segundos: float = 4.0) -> str | None:
    """Pregunta por broadcast "buscar amec"; el ESP32 responde y así se sabe su IP."""
    s = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
    s.setsockopt(socket.SOL_SOCKET, socket.SO_BROADCAST, 1)
    s.settimeout(0.5)
    try:
        for _ in range(int(segundos / 0.5)):
            s.sendto(f"buscar {NOMBRE_EN_RED}".encode(), ("255.255.255.255", PUERTO_ESP32))
            try:
                datos, (ip, _puerto) = s.recvfrom(64)
            except socket.timeout:
                continue
            if NOMBRE_EN_RED.encode() in datos:
                return ip
    finally:
        s.close()
    return None


def pedir(url: str, datos: bytes | None = None, cabeceras: dict | None = None, metodo: str = "GET") -> dict:
    pedido = urllib.request.Request(url, data=datos, method=metodo, headers=cabeceras or {})
    with urllib.request.urlopen(pedido, timeout=30) as r:
        return json.loads(r.read().decode() or "{}")


def subir(host: str, nombre: str, contenido: bytes) -> None:
    limite = uuid.uuid4().hex
    cuerpo = (
        f"--{limite}\r\n"
        f'Content-Disposition: form-data; name="archivo"; filename="{nombre}"\r\n'
        "Content-Type: application/octet-stream\r\n\r\n"
    ).encode() + contenido + f"\r\n--{limite}--\r\n".encode()
    r = pedir(f"http://{host}/api/subir?clave={urllib.parse.quote(CLAVE)}", cuerpo,
              {"Content-Type": f"multipart/form-data; boundary={limite}"}, "POST")
    if not r.get("ok"):
        raise RuntimeError(r)


def borrar(host: str, nombre: str) -> None:
    try:
        pedir(f"http://{host}/api/borrar?clave={urllib.parse.quote(CLAVE)}&ruta={urllib.parse.quote(nombre)}",
              b"", metodo="POST")
    except Exception:  # noqa: BLE001 - si no existía, no importa
        pass


def empaquetar() -> bytes:
    """index.html con estilo.css y app.js incrustados, comprimido con gzip."""
    html = (CARPETA / "index.html").read_text(encoding="utf-8")

    def incrustar_css(m: re.Match) -> str:
        return "<style>\n" + (CARPETA / m.group(1)).read_text(encoding="utf-8") + "\n</style>"

    def incrustar_js(m: re.Match) -> str:
        codigo = (CARPETA / m.group(1)).read_text(encoding="utf-8").replace("</script", "<\\/script")
        return "<script>\n" + codigo + "\n</script>"

    html = re.sub(r'<link rel="stylesheet" href="([\w.-]+\.css)">', incrustar_css, html)
    html = re.sub(r'<script src="([\w.-]+\.js)"></script>', incrustar_js, html)
    return gzip.compress(html.encode("utf-8"), compresslevel=9, mtime=0)


def main() -> int:
    args = [a for a in sys.argv[1:] if not a.startswith("--")]
    if args:
        host = args[0]
    else:
        print(f"Buscando el ESP32 \"{NOMBRE_EN_RED}\" en la red ...")
        host = buscar_esp32()
        if host is None:
            print("  No respondió. ¿Está encendido y en la misma red Wi-Fi que esta PC?")
            print("  Escriba la IP que muestra el Monitor Serie: python subir_pagina.py 192.168.1.113")
            return 1
        print(f"  Encontrado en {host}")
    sin_empaquetar = "--sin-empaquetar" in sys.argv
    print(f"Subiendo la página a http://{host}/ ...")
    try:
        if sin_empaquetar:
            for a in sorted(p for p in CARPETA.iterdir() if p.is_file()):
                subir(host, a.name, a.read_bytes())
                print(f"  OK  {a.name}  ({a.stat().st_size / 1024:.1f} KB)")
            borrar(host, "/index.html.gz")
        else:
            paquete = empaquetar()
            original = sum(p.stat().st_size for p in CARPETA.iterdir() if p.is_file())
            subir(host, "index.html.gz", paquete)
            print(f"  OK  index.html.gz  ({original / 1024:.1f} KB -> {len(paquete) / 1024:.1f} KB comprimido)")
            for viejo in ("/index.html", "/estilo.css", "/app.js"):
                borrar(host, viejo)  # ya van dentro del paquete
        d = pedir(f"http://{host}/api/archivos")
    except Exception as e:  # noqa: BLE001 - mostrar cualquier fallo al alumno
        print(f"  ERROR: {e}")
        print("  ¿El ESP32 está encendido y en la misma red? Pruebe con la IP: python subir_pagina.py 192.168.1.113")
        return 1
    print("  En el ESP32: " + ", ".join(f"{a['n']} ({a['b'] / 1024:.1f} KB)" for a in d["archivos"]))
    print(f"Listo. Abra http://{host}/ (recargue la página si ya estaba abierta).")
    return 0


if __name__ == "__main__":
    sys.exit(main())
