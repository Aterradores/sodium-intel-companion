# Sodium Intel Companion

**LightCPU 1 · Alpha 0.5.1-alpha.1** · Minecraft Java 26.3 · Fabric · MIT

Mod de cliente para mejorar el uso de CPU y memoria al renderizar Minecraft con Sodium, especialmente en equipos Intel con Vulkan en Windows. Integra optimizaciones opcionales para Iris y conserva el trabajo de LightWind sobre iluminación, sombras y movimiento de hojas.

[Descargar la Alpha](https://github.com/Aterradores/sodium-intel-companion/releases/tag/v0.5.1-alpha.1) · [Informar de un problema](https://github.com/Aterradores/sodium-intel-companion/issues) · [Resultados de pruebas](BENCHMARKS.md)

## Instalación

1. Prepara un perfil de prueba de Minecraft Java 26.3 con Java 25, Fabric Loader 0.20.1 y Fabric API 0.168.0 para 26.3.
2. Instala [Sodium](https://modrinth.com/mod/sodium) 0.9.4 para 26.3. El manifiesto admite también 0.9.3, pero la optimización de visibilidad requiere 0.9.4.
3. Para usar shaders, añade [Iris](https://modrinth.com/mod/iris) 1.12.3 para 26.3. Las optimizaciones específicas de LightWind se probaron con [MakeUp Ultra Fast](https://modrinth.com/shader/makeup-ultra-fast-shaders) 9.6b en calidad media.
4. Coloca únicamente el JAR principal de esta Alpha en la carpeta `mods` del perfil. Retira cualquier copia anterior de Sodium Intel Companion. Conserva una copia de seguridad antes de probar versiones preliminares.
5. Selecciona Vulkan y reinicia el juego. Consulta `/sodiumintel status` para revisar el estado del mod.

## Qué incluye

- Índices de chunks y consultas de partículas ambientales con menos trabajo repetido.
- Visibilidad compacta para el recolector de respaldo de Sodium, con retorno al árbol original si se requiere una operación especial.
- Menos asignaciones al preparar vistas de color, mapas de texeles y etiquetas de Iris. Los destinos de textura se resuelven en cada llamada.
- Búsqueda directa de calificadores GLSL durante la carga. LightWind reconoce por huella los programas compatibles.
- Gestión de transferencias, caché de canalizaciones y liberación diferida de recursos Vulkan.

## Estado y próximos pasos

Es una **Alpha experimental**. El desarrollo continuará. La prioridad es investigar los tirones que persisten durante la carga de chunks, separar el tiempo de espera de Vulkan de las pausas de Java y medir el consumo de CPU en más equipos Intel. También se buscarán mejoras de compatibilidad con futuras versiones de Sodium e Iris. No hay fechas comprometidas.

La referencia de pruebas es una Intel UHD 620 en Windows. Los resultados dependen de la escena, el controlador y la JVM. El mod mantiene el recolector elegido por el usuario.

Para contribuir, indica GPU, controlador, versión de Windows, Java, opciones de memoria, versiones de los mods, shader y pasos para reproducir el problema. Retira datos personales y credenciales de cualquier registro que compartas.

## Compilar

Usa JDK 25 y el Gradle Wrapper incluido. En Windows ejecuta `.\gradlew.bat test jar sourcesJar`. En Linux o macOS usa `./gradlew test jar sourcesJar`. Los archivos se generan en `build/libs`.

Algunas pruebas de regresión requieren muestras locales de MakeUp. Se omiten si faltan. Para habilitarlas, indica `-Pao_test_resources=<directorio>` con los archivos `makeup/ao-9.6b.glsl` y `makeup/ao-9.6b-iris-1.12.3.glsl`, y `-Plightwind_fixtures=<directorio>` con los GLSL generados por Iris para la versión probada. No subas esos archivos al repositorio.

## Licencia y créditos

Código del proyecto bajo [MIT](LICENSE). Autor del mod, Emilio. Proyecto independiente, sin afiliación oficial con Intel, Mojang, Microsoft, Sodium, Iris o Fabric. Minecraft, los mods externos y el paquete de shaders de Javier Garduño se obtienen por separado y conservan sus propias licencias. El Gradle Wrapper se distribuye bajo [Apache 2.0](https://github.com/gradle/gradle/blob/master/LICENSE).
