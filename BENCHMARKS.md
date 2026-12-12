# Resultados y límites de LightCPU 1

Las mediciones se hicieron con LightCPU 1 frente a LightWind 1. Las 98 clases compiladas del mod en 0.5.1-alpha.1 coinciden byte por byte con las de LightCPU 1. Solo se actualizaron los metadatos de Fabric. Se ejecutaron 92 pruebas de Java con las muestras de shaders locales.

**Equipo de referencia** · Windows, Intel UHD Graphics 620, controlador 31.0.101.2141, Temurin 25, G1, heap de 2 a 4 GiB. Minecraft 26.3 con Fabric Loader 0.20.1, Sodium 0.9.4, Iris 1.12.3, MakeUp Ultra Fast 9.6b medio y Vulkan. Resolución de 960 × 540, dos trabajadores de chunks.

Dos procesos independientes por versión y escenario, en orden normal e inverso. La escena fija usa un dosel de roble y ocho chunks de distancia durante 450 segundos por versión. El vuelo recorre terreno pregenerado a doce chunks durante dos recorridos de 2.400 ticks por versión.

| Métrica | LightWind fijo | LightCPU fijo | LightWind vuelo | LightCPU vuelo |
|---|---:|---:|---:|---:|
| FPS | 28,96 | 28,90 | 34,97 | 35,84 |
| CPU del proceso en ms por fotograma | 11,94 | 11,31 | 94,44 | 90,48 |
| Asignaciones Java en MiB/s | 6,29 | 5,15 | 144,76 | 142,53 |
| Percentil 99 en ms | 40,03 | 39,74 | 55,86 | 54,09 |
| Fotogramas de más de 50 ms | 18 | 28 | 183 | 167 |
| Fotogramas de más de 75 ms | 5 | 2 | 38 | 35 |
| Mayor pausa de Java en ms | 100,92 | 99,25 | 89,15 | 81,72 |

El uso de CPU por fotograma incluye los hilos del servidor integrado. La variación entre pares fue considerable. En la escena fija se midieron +1,11 % y −11,43 %, y en vuelo −11,90 % y +4,23 %. La carga de chunks no fue idéntica en cada recorrido. Aún hay tirones sin coincidencia con las pausas de Java. No se midió consumo eléctrico.

En dos fases del viento coincidieron la geometría, las matrices de cámara y siete programas GLSL. Variaron 8 y 53 píxeles de 518.400 frente a 8 y 45 al repetir la referencia. No se garantiza equivalencia en otros equipos o shaders.

La Alpha se distribuye para recoger más datos. Son especialmente útiles las comparaciones en el mismo mundo con igual distancia de renderizado, resolución, shader, versión de Java y recolector.
