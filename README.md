# Mi Turno – prototipo Android

Proyecto inicial Android nativo (Kotlin + Jetpack Compose) para probar ciclos 9x3, 8x4 y 10x5.

## Incluye
- Calendario mensual con cálculo de trabajo y descanso.
- Selección de turnos 9x3, 8x4 y 10x5.
- Secciones iniciales de perfil y amigos.

## Compilar el APK desde GitHub
1. Sube el contenido de esta carpeta a un repositorio de GitHub.
2. Abre la pestaña **Actions** del repositorio.
3. Selecciona **Build Mi Turno APK** y pulsa **Run workflow**, o espera a que termine la compilación automática tras subir los archivos.
4. Abre la ejecución terminada y descarga el artefacto **MiTurno-debug-apk**.
5. Descomprime el artefacto en el teléfono e instala `app-debug.apk`.

## Importante
Este es un prototipo de interfaz y cálculo local. Todavía no tiene cuentas reales, sincronización entre usuarios, solicitudes de amistad, reglas de privacidad ni notificaciones push. Esas funciones requieren configurar un proyecto Firebase y añadir su configuración segura antes de distribuir la aplicación.
