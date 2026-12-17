--[[
Receptor del gemelo digital AMEC.
STEAM Robotics Academy · Avanzado II · Semana 46.
Script de simulación NO HILADO, hijo del objeto AMEC, con el nombre "gemelo".
Reemplaza al script "controlador": solo UN script debe mover las ruedas.

Escucha por UDP (puerto 5005) los datagramas que el ESP32 envía cada 50 ms:
    {"seq":12,"t_ms":34567,"wL":4.545,"wR":4.545,"v":0.15,"w":0.0}
y copia wL y wR [rad/s] a los motores del gemelo. El gemelo NO calcula la
cinemática: imita lo que el ESP32 mandó a las ruedas del robot real.

Autodescubrimiento: el ESP32 empieza enviando por broadcast. Cada segundo este
script le responde {"gemelo":"hola"}; así el ESP32 aprende la IP de esta PC y
pasa a enviar directo (unicast), que pierde muchos menos paquetes.

Watchdog: si pasan 500 ms sin datagramas (se cayó el ESP32 o la red), el
gemelo se detiene; nunca se queda andando con la última velocidad.

LuaSocket (socket) y dkjson vienen incluidos con CoppeliaSim: no hay que
instalar nada. Si su CoppeliaSim no los trae, este script lo avisa en rojo
y hay que usar la opción B: el puente Python gemelo/puente_gemelo.py.
La primera vez, Windows puede pedir permiso de red (firewall) para
CoppeliaSim: permita la comunicación en redes privadas.
]]

-- pcall = "intentar": si la biblioteca no existe, no se cae el script.
local hayLuaSocket, socket = pcall(require, 'socket')
local hayJson, json = pcall(require, 'dkjson')

local PUERTO = 5005           -- el mismo que el ESP32 usa en {"cmd":"twin",...}
local WATCHDOG = 0.5          -- [s] sin datos durante este tiempo -> detener
local W_RUEDA_LIMITE = 30.0   -- [rad/s] valores más grandes se recortan
local PERIODO_HOLA = 1.0      -- [s] cada cuánto se responde "hola" al ESP32
local ultimoHola = -math.huge

local udp, leftMotor, rightMotor
local ultimaSecuencia = -1
local ultimoDato = -math.huge -- hora (reloj real) del último datagrama aceptado
local recibiendo = false

local function recortar(x)
    return math.max(-W_RUEDA_LIMITE, math.min(W_RUEDA_LIMITE, x))
end

local function fijarRuedas(wL, wR)
    sim.setJointTargetVelocity(leftMotor, wL)
    sim.setJointTargetVelocity(rightMotor, wR)
end

-- Convierte el texto recibido en una tabla; nil si no es un mensaje válido.
local function decodificar(texto)
    local ok, m = pcall(json.decode, texto)
    local function finito(x)
        return type(x) == 'number' and x == x and x ~= math.huge and x ~= -math.huge
    end
    if not ok or type(m) ~= 'table' or not finito(m.seq)
        or m.seq < 0 or m.seq > 4294967295 or m.seq % 1 ~= 0
        or not finito(m.wL) or not finito(m.wR) then
        return nil
    end
    return m
end

-- Lee TODO lo que llegó desde el paso anterior y se queda con el más nuevo.
-- settimeout(0) hace que receivefrom() no espere: si no hay nada, devuelve nil.
local function leerMasNuevo(ahora)
    local elegido = nil
    while true do
        local texto, ip, puerto = udp:receivefrom()
        if not texto then
            break
        end
        local m = decodificar(texto)
        -- seq más grande = más nuevo. Si hubo un silencio largo (el ESP32 se
        -- reinició y su seq volvió a 1), se acepta igual.
        if m and (m.seq > ultimaSecuencia or ahora - ultimoDato > WATCHDOG) then
            ultimaSecuencia = m.seq
            ultimoDato = ahora
            elegido = m
            elegido.ip = ip
            elegido.puerto = puerto
        end
    end
    return elegido
end

function sysCall_init()
    sim = require('sim')
    leftMotor = sim.getObject('../leftMotor')
    rightMotor = sim.getObject('../rightMotor')
    fijarRuedas(0, 0)

    if not (hayLuaSocket and hayJson) then
        sim.addLog(sim.verbosity_errors,
            'gemelo: esta escena requiere LuaSocket y dkjson. Instale una versión de CoppeliaSim que incluya esas bibliotecas.')
        return
    end

    -- IMPORTANTE: udp4 + '0.0.0.0'. Con socket.udp() y '*', LuaSocket abre un
    -- socket solo-IPv6 (:::5005) y los paquetes IPv4 del ESP32 nunca llegan.
    udp = (socket.udp4 or socket.udp)()
    local ok, err = udp:setsockname('0.0.0.0', PUERTO)
    if not ok then
        sim.addLog(sim.verbosity_errors,
            'gemelo: no se pudo abrir el puerto UDP ' .. PUERTO .. ' (' .. tostring(err) .. ')')
        udp:close()
        udp = nil
        return
    end
    udp:settimeout(0)
    print('gemelo: escuchando al ESP32 por UDP en el puerto ' .. PUERTO)
end

function sysCall_actuation()
    if not udp then
        return
    end
    local ahora = sim.getSystemTime()  -- reloj real [s]: la red vive en tiempo real
    local m = leerMasNuevo(ahora)
    if m then
        fijarRuedas(recortar(m.wL), recortar(m.wR))
        -- "hola" al ESP32: le dice la IP de esta PC (autodescubrimiento)
        if ahora - ultimoHola >= PERIODO_HOLA then
            udp:sendto('{"gemelo":"hola"}', m.ip, m.puerto)
            ultimoHola = ahora
        end
        if not recibiendo then
            print('gemelo: recibiendo del ESP32 ' .. tostring(m.ip))
            recibiendo = true
        end
    elseif recibiendo and ahora - ultimoDato > WATCHDOG then
        fijarRuedas(0, 0)
        print('gemelo: 500 ms sin datos del ESP32, gemelo detenido')
        recibiendo = false
    end
end

function sysCall_cleanup()
    if leftMotor and rightMotor then
        pcall(fijarRuedas, 0, 0)
    end
    if udp then
        udp:close()
    end
end
