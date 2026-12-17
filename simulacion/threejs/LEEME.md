# Prueba alternativa con Three.js

Esta prueba reemplaza temporalmente a CoppeliaSim como receptor. El ESP32 manda
el mismo JSON UDP al PC; un puente de Python recibe UDP en el puerto 5005 y la
página Three.js muestra el carrito moviéndose con `v` y `w`.

## Iniciar

1. Detén la simulación de CoppeliaSim para liberar UDP 5005. No hace falta cerrar
   Arduino IDE ni cambiar/regrabar el ESP32.
2. En la página del ESP32, configura la IP actual de esta PC como destino del
   gemelo y conserva el puerto 5005. Ambos equipos deben estar en la misma red.
3. En PowerShell, desde esta carpeta ejecuta:

   ```powershell
   py -3 puente_threejs.py
   ```

4. Abre `http://127.0.0.1:8080` en el navegador de esta PC.
5. Inclina el brazalete. El panel debe mostrar paquetes, secuencia, IP de origen
   y velocidades, y el carrito debe avanzar/girar cuando `v` o `w` sean distintos
   de cero. En neutro también deben llegar paquetes con velocidades cero.

La página carga Three.js desde jsDelivr, por lo que el navegador necesita acceso
a internet. El servidor HTTP solo escucha en localhost; el receptor UDP escucha
en todas las interfaces para aceptar al ESP32.

Si Windows pregunta por acceso de red para Python, permite la comunicación en la
red que estés usando. No desactives el firewall. Si el bridge dice que el puerto
5005 ya está ocupado, la simulación de CoppeliaSim aún no se detuvo.

Detén el puente con `Ctrl+C`. Luego puedes volver a iniciar CoppeliaSim; ambos
programas no pueden escuchar UDP 5005 al mismo tiempo.
