# Perfiles del controlador · 0.5.2-alpha.25+linux-anv

[Usar Alpha.25](#3-uso-en-alpha25) · [Perfiles de MakeUp](#ajustes-de-makeup) · [Diagnóstico de tirones](#4-revisar-los-tirones-durante-una-partida-en-linux) · [Volver atrás](#aislar-una-opción-o-volver-atrás)

[Resultados de la Fase 6](PHASE-6.md) · [Combinación opcional con Java Runtime Companion](README.md#recommended-companion)

La guía actual empieza en la sección 3. La primera sección conserva la investigación de Alpha.10 y sus cifras históricas.

## 1. Auditoría de Alpha.10

Las líneas de esta sección corresponden a las fuentes originales de Alpha.10 (`sodium-intel-companion-0.5.2-alpha.10-sources.jar`, en el archivo histórico del proyecto), bajo `dev/sodiumintel`. Los mixins están en `mixin/`. El registro local confirma UHD 620, Vulkan 1.4.363, Mesa 26.3.3, mapeo persistente, Sodium 0.9.4, Iris 1.12.3 y MakeUp 9.6b. El plugin anterior admitía **46 de 61 mixins** con esas versiones, glsl-transformer 3.0.0-pre3 y las opciones de fábrica. Que el plugin admita un mixin no demuestra que cada inyección opcional haya encontrado su destino, ni mide su coste.

Los datos comunicados equivalen a +4,94 ms en p50, +4,29 ms en p98 y +4,14 ms en p99,5 al convertir los FPS de cada percentil. La diferencia entre las medias de 48 y 43 FPS equivale a +2,42 ms por cuadro. Son medidas distintas. Faltan trazas CPU y GPU sincronizadas para identificar una causa.

| Prioridad de prueba | Líneas originales | Trabajo posible |
|---|---|---|
| 1 · CPU y comandos Vulkan por dibujo | `IntelHardware.java` 51–62, 425–430, 572–599. `IrisVulkanShaderBindingsMixin.java` 66–195, `IrisVulkanSamplerHeapFrameMixin.java` 29–60 y `VulkanBindingPlanPolicy.java` 84–117 | El filtro acepta Intel Vulkan, incluido ANV. Por cada bind puede resolver texturas, recorrer samplers, mantener la copia de descriptores, hacer flush, enlazar conjuntos y enviar descriptores. Sustituye trabajo de Iris. Hay que comparar ambos caminos. |
| 2 · CPU por dibujo | `IrisExtendedShaderMixin.java` 57–161, `IrisDrawUniformMixin.java` 25–64 e `IrisUniformLayoutMixin.java` 23–37 | Sustitución de apply, comprobación de variantes, preparación de recursos y escritura de uniformes. `DrawUniformAudit.java` 8–46 solo copia y compara con auditoría explícita. |
| 3 · CPU por región y pasada | `TerrainFaceCacheMixin.java` 25–46, `ChunkRenderListFaceCacheMixin.java` 24–38, `FaceCullingCachePolicy.java` 8–17, `SodiumWindPauseRendererMixin.java` 62–95, 122–172, 246–261, `SodiumRenderRegionWindMixin.java` 20–25, 75–101 | Pruebas de caché, llamadas envueltas y estado de región aunque el viento esté inactivo. Con cámara inmóvil la clave de caras tiene salida rápida. |
| 4 · Seguimiento de sombras | `IrisShadowPolicyMixin.java` 20–66, `IrisShadowTrackerMixin.java` 18–35, `SodiumShadowDrawTrackMixin.java` 11–15, `ShadowPassPolicy.java` 138–199 y `IrisVulkanGraphicsPipelineMixin.java` 93–125, 145–173 | El registro acredita la evaluación de sombreadores. Los interceptores comprueban estados por pasada, dibujo o enlace de pipeline. La elegibilidad de sombra no demuestra que se haya construido una variante. |
| 5 · CPU y GPU durante subidas | `IntelCompanion.java` 53–70, `MappedStagingBufferMixin.java` 49–120, `BufferArenaCopyBatchMixin.java` 32–75, `TerrainBarrierPolicy.java` 57–106, 260–365 y `VulkanCommandEncoderMixin.java` 40–56, 127–179 | Al disponer de mapeo persistente, ANV podía reconsultar fences y cambiar la agrupación de copias y barreras. Afecta a la sincronización de GPU cuando hay transferencias. Menor prioridad en una escena estática sin subidas. |
| 6 · Cambio efectivo del trabajo de GPU | `IrisCompositePassElisionMixin.java` 34–103 y `CompositePassElisionPolicy.java` 65–111 | El registro confirma que se omitieron composite1 y composite2. Se eliminan dos pasadas. La magnitud y el signo del efecto requieren medición. |
| Ya protegidos en Alpha.10 | `MakeUpShaderCompilerMixin.java` 59–92, `MakeUpLightWind.java` 46–50, `IrisVulkanGraphicsShaderMixin.java` 60–78, 120–144, 294–312, `CutoutPrepassPolicy.java` 27–46, `SodiumCutoutPrepassMixin.java` 66–84 y `WindPausePolicy.java` 117–129 | La comprobación WDDM impedía armar las variantes STATIC, profundidad y sombras rápidas en ANV. No hay evidencia de una segunda pasada CUTOUT ni de cálculo adicional de viento en GPU. El cambio AO era independiente y requería una coincidencia del shader. |
| Destrucción y recarga | `DestructionQueueMixin.java` 53–67, `DestructionPacingPolicy.java` 42–50, `ArenaAggregatorMixin.java` 45–51, 83–86, `WddmDestructionBridge.java` 17–61 y `RendererReloadStaging.java` 23–54 | El destructor asíncrono ya se desviaba a la ruta original en Mesa. Había envoltorios y el puente se consultaba en cierre o descarga. Reutilizar staging durante la recarga no explica por sí mismo un coste regular por cuadro. |
| Captura | `IntelMixinPlugin.java` 15–42, 103–137, `FrameMetricsMixin.java` 12–16, `FrameCapture.java` 104–116 y `TerrainUploadCaptureMixin.java` 14–29 | Había un aviso por cuadro y comprobaciones de subida. Las queries de `GpuEncoderMixin` y `GpuSubmissionMixin`, los envoltorios de bind/clear y los tres temporizadores de compilación de Iris ya exigían activación explícita. |

## 2. Matriz de selección

La tabla enumera el registro completo. **Antes en Mesa** significa selección por el plugin de Alpha.10 con las versiones indicadas. Windows conserva esa selección. «Sí» indica instalación del interceptor, sujeta a las condiciones de hardware, pack y versión. Los ajustes de perfil y todos los `override.*` requieren reiniciar.

| Política o bandera | Mixins | Antes en Mesa | WDDM | ANV | Aplicación |
|---|---|---|---|---|---|
| Detección | FrontendGpuDeviceAccess | Sí | Sí | Sí | Fijo |
| Tamaño de búfer por región | MeshTimeBufferMixin | Sí | Sí | Sí | Fijo |
| MESH_MEMORY y stagingAwareScheduling | ChunkBuildBuffersMixin | Sí | Sí | Sí | El mixin se instala en ambos. Solo WDDM reduce la reserva por defecto. |
| integratedWorkerHeadroom | ChunkBuilderMixin | Sí | Sí | Sí | Recarga, ajuste apagado |
| WDDM_DESTRUCTION | DestructionQueueMixin, ArenaAggregatorMixin | Sí | Sí | No | Reinicio, ejecución exclusiva de WDDM |
| Crecimiento de arena | ArenaGeometryGrowthMixin | No | No | No | Reinicio, WDDM experimental o captura GPU |
| MAPPED_STAGING | MojangStagingAccess, MappedStagingAccess, RegionStagingLifecycleMixin | Sí | Sí | No | Reinicio |
| MAPPED_STAGING o WDDM_DESTRUCTION | SodiumRendererReloadMixin | Sí | Sí | No | Reinicio |
| MAPPED_STAGING o TERRAIN_BARRIERS | MappedStagingBufferMixin | Sí | Sí | No | Reinicio |
| TERRAIN_BARRIERS o WDDM_DESTRUCTION | VulkanCommandEncoderAccess | Sí | Sí | No | Reinicio |
| TERRAIN_BARRIERS | BufferArenaCopyBatchMixin, VulkanCommandEncoderMixin | Sí | Sí | No | Reinicio |
| BINDING_PLAN | IrisVulkanPackResourcesAccess, IrisVulkanSamplerHeapAccess, IrisVulkanSamplerHeapFrameMixin, IrisVulkanShaderBindingsMixin | Sí | Sí | Sí | Reinicio |
| EXTENDED_SHADER | IrisExtendedShaderMixin, IrisExtendedShaderVariantMixin | Sí | Sí | Sí | Reinicio |
| DRAW_UNIFORMS | IrisDrawUniformMixin, IrisUniformLayoutMixin | Sí | Sí | Sí | Reinicio |
| IRIS_VIEWS en ANV | AnvRenderPassKeysMixin, AnvWorldResourcesMixin, AnvTextureLookupMixin | No | No | Sí | Reinicio |
| IRIS_VIEWS | IrisColorViewsMixin, IrisQualifierMixin, IrisTexelMapMixin, IrisPhaseNameMixin, IrisSamplerViewsMixin | Sí | Sí | Sí | Reinicio |
| CHUNK_INDEX | ClientChunkIndexMixin | Sí | Sí | No | Reinicio |
| AMBIENT_PLAN | AmbientSamplerAccess, AmbientSystemAccess, ClientAmbientParticlesMixin | Sí | Sí | Sí | Reinicio |
| AMBIENT_PLAN | AnvParticleMixin, AnvCollisionShapeMixin | No | No | Sí | Reinicio. Solo cliente 26.3 con Mesa ANV. |
| COMPACT_FOREST o ANV_ASYNC_CULLING | CompactFallbackMixin | Sí | Sí | Sí | Reinicio. La selección de emergencia y la asíncrona tienen controles independientes. |
| ANV_ASYNC_CULLING | AnvPortalMixin | No | No | Sí | Reinicio. Solo para la visibilidad por rayos de Sodium 0.9.4. |
| FACE_CULLING_CACHE | TerrainFaceCacheMixin, ChunkRenderListFaceCacheMixin | Sí | Sí | No | Reinicio |
| MAKEUP_LIGHT_WIND, AO, ANV_TERRAIN, ANV_SUN_RAYS, ANV_BLOOM, ANV_DBAO o ANV_CLOUDS | MakeUpShaderCompilerMixin | Sí | Sí | Sí | Reinicio. En ANV se activan por defecto terreno, rayos de luz, resplandor, oclusión ambiental y nubes. |
| ANV_SODIUM_TERRAIN | AnvSodiumShaderMixin, AnvSodiumVariantMixin | No | No | Sí | Reinicio. Sodium 0.9.4 y recursos verificados |
| ANV_GPU_ECO | AnvInputMixin | No | No | Opcional | Reinicio. El gancho de lectura se comparte con ANV_INPUT_PACING. |
| ANV_PATRIX_CTM | ContinuityPackMixin, ContinuityPredicatesMixin, ContinuityPredicatesFactoryMixin, ContinuityQuadProcessorsMixin, ContinuitySpriteMixin, ContinuityResetMixin | No | No | Condicional | Reinicio. Solo con Continuity 3.0.1+26.3, ETF y EMF. |
| ANV_INPUT_PACING | AnvInputMixin, AnvSubmitMixin | No | No | Sí | Reinicio. Solo con margen reiterado en Vulkan |
| WIND_PAUSE, SHADOW_PASS o CUTOUT_PREPASS | IrisShadowPolicyMixin, IrisShadowTrackerMixin, IrisVulkanGraphicsShaderMixin, IrisVulkanGraphicsPipelineMixin | Sí | Sí | No | Reinicio, ciclo del pack y límites de sombras compartidos |
| WIND_PAUSE | SodiumRenderRegionWindMixin, SodiumWindPauseRendererMixin | Sí | Sí | No | Reinicio |
| SHADOW_PASS | SodiumShadowDrawTrackMixin | Sí | Sí | No | Reinicio |
| CUTOUT_PREPASS | SodiumCutoutPrepassMixin | Sí | Sí | No | Reinicio |
| COMPOSITE_ELISION | IrisCompositePassElisionMixin | Sí | Sí | Sí | Reinicio, solo pares demostrados redundantes |
| FRAME_CAPTURE | FrameMetricsMixin, TerrainUploadCaptureMixin | Sí | Sí | No | Reinicio para instalar, captura por comando |
| sodiumintel.irisProfiler | IrisBindProfileMixin, IrisClearProfileMixin | No | No | No | Reinicio |
| sodiumintel.diagnostics | IrisComputePipelineTimingMixin, IrisGraphicsPipelineTimingMixin, IrisMipmapPipelineTimingMixin, VulkanDevicePipelineCacheMixin, VulkanRenderPassMixin, VulkanRenderPipelineMixin | No | No | No | Reinicio |
| sodiumintel.gpu | GpuEncoderMixin, GpuSubmissionMixin, GpuQueueMixin | No | No | No | Reinicio |
| sodiumintel.gpu y sodiumintel.gpu.detail | GpuShadowMixin, GpuCompositeMixin, GpuLayerMixin | No | No | No | Reinicio |

## 3. Uso en Alpha.25

**Crecimiento de búferes de terreno en ANV.** La opción `ANV_GEOMETRY` modifica solo la primera reserva vacía de geometría de 32 MiB en Sodium 0.9.4 para Minecraft 26.3. Se reservan 320 MiB si el dispositivo es una UHD 620 integrada de Mesa ANV con identificador 0x5917, está activo el índice de texturas conectadas de Patrix, la distancia es de 12 chunks y la JVM detecta al menos 16 GiB de RAM con 2 GiB libres. Esto aumenta la primera reserva en 288 MiB. No se cambian las solicitudes con geometría, los índices ni la política posterior de crecimiento y liberación. El tamaño solicitado a Vulkan y la memoria residente del proceso son medidas distintas.

Se puede desactivar en las opciones de vídeo de Intel, con `override.ANV_GEOMETRY=false` en el archivo de perfil o con `-Dsodiumintel.disable_anv_geometry=true`. Los cambios requieren reiniciar.

**Respuesta con Java Runtime Companion.** En Mesa ANV, con lectura de entrada adaptativa, sin límite de FPS ni VSync, la Alpha.24 aprovecha esperas de GPU repetidas en cuadros con carga de CPU. Requiere la vista SPI. Sin el proveedor conserva la política anterior. El modo de ahorro de GPU, la presión crítica y un GC terminado en los últimos 16 ms desactivan la predicción adicional.

El predictor usa el menor margen de tres cuadros consecutivos. Exige bloqueo real y reserva 2,5 ms. Con un margen de al menos 7 ms en las tres muestras y un bloqueo real final de al menos 3 ms, la espera puede crecer 2 ms por cuadro hasta 6,5 ms. En condiciones normales se mantienen los límites de 1 y 5 ms. Con más de 20 ms de trabajo fuera de la espera, solo se permiten muestras con ese margen amplio y el techo baja a 2 ms. Se descartan las muestras que superan 25 ms de trabajo. La predicción mixta siempre se limita a un cuarto del cuadro. Para volver al predictor de Alpha.23 se puede usar `-Dsodiumintel.disable_responsive_pacing=true`. Se usa el mayor presupuesto de las dos políticas y se duerme una sola vez. Se mantienen los puntos originales de lectura SDL, envío, espera de semáforos y presentación.

`/sodiumintel status` indica en cuántos cuadros la predicción adicional determinó la espera. Para aislarla, iniciar con `-Dsodiumintel.disable_mixed_pacing=true`. Para apagar ambas políticas, usar `override.ANV_INPUT_PACING=false` y reiniciar. El intervalo de lectura a presentación mide una parte de la respuesta del cliente. No incluye toda la latencia física de entrada y pantalla.

**MakeUp Bajo con G1 en Java 25.** Alpha.22 conserva la configuración de Java del lanzador. En el ensayo habitual usamos 512 MiB iniciales y 4096 MiB máximos. Para repetir la serie de G1 ajustado, usa un perfil de prueba con estos argumentos. Sustituye los selectores de recolector, límites de memoria y opciones equivalentes que ya estén en ese perfil.

```text
-XX:+UseG1GC
-XX:MaxGCPauseMillis=12
-Xms1536m
-Xmx4096m
-XX:ReservedCodeCacheSize=512m
-XX:CICompilerCount=2
```

El objetivo de 12 ms guía al recolector. Las pausas pueden superarlo. El perfil aumenta en 1 GiB el tamaño inicial del montón y reserva hasta 512 MiB de espacio de direcciones para el código compilado. La opción `-XX:CICompilerCount=2` deja dos hilos para la compilación de Java. Puede prolongar el calentamiento de otras cargas. La JVM asigna páginas a la caché de código conforme las necesita. El límite del montón sigue en 4 GiB. Para volver a los valores previos, selecciona el perfil original. La comparación y los datos de cada tramo se incluyen en `VALIDACION.md` de la entrega.

**Recursos de Iris 1.12.3.** En Intel Mesa ANV cada caché mantiene las 40 descripciones de pasada más recientes. Cada acierto mueve la descripción al frente. Solo se incorporan claves tras una devolución válida de Iris. Iris conserva la autoridad sobre los objetos Vulkan. Antes de devolver un resultado se consulta su mapa activo. Para los recursos de cada dibujo se reutiliza un mapa pequeño de tamaño ampliable y se buscan los nombres de textura de las unidades 0, 1 y 2 en el orden de Iris. La auditoría comprueba directamente los formatos, las operaciones de carga y las disposiciones de los adjuntos de Iris en cada acierto. Registra `pass_key_checks`, `texture_checks` y `mismatches`. Para aislar estas tres rutas usa `-Dsodiumintel.disableAnvDrawReuse=true` y reinicia. También se pueden deshabilitar junto con las optimizaciones previas de vistas mediante `override.IRIS_VIEWS=false`.

**Nubes y reflejos.** En los programas reconocidos de MakeUp Ultra Fast 9.6b Bajo, si la textura de ruido solo tiene un nivel, el shader evita recorrer la nube cuando su aporte es cero y se detiene al saturar la opacidad. Conserva el primer contacto, la iluminación, las muestras anteriores a la saturación y la rama original para texturas con más niveles. El registro `SODIUMINTEL_ANV_CLOUDS` indica la etapa (`sky` o `water`), el resultado (`applied` o `skipped`) y el motivo. Si una transformación anterior cambia la función o la llamada esperadas, se conserva el programa recibido. Para desactivar el parche del cielo y del agua usa **Nubes y reflejos de MakeUp** o guarda `override.ANV_CLOUDS=false` en `config/sodium-intel.properties` con el cliente cerrado. Este ajuste funciona independientemente de `ANV_TERRAIN` y `ANV_DBAO`.

**Presión de Java.** Cuando está instalado Java Runtime Companion, su inicializador entrega una vista de solo lectura mediante `java-runtime-companion:spi`. El planificador ANV la consulta una vez antes de leer la entrada. Con presión elevada o crítica, o durante los primeros 16 ms tras una pausa de GC, puede aplazar la consulta periódica del modo de pantalla de `ANV_GPU_ECO` hasta el siguiente fotograma elegible. La consulta inicial se ejecuta de inmediato. Con el ahorro de GPU desactivado por defecto no hay trabajo que aplazar. El puente deja intactos los envíos, las esperas, la presentación y el terreno.

Con `-Dsodiumintel.auditCpu=true`, al cerrar el cliente se registran en `SODIUMINTEL_CPU_AUDIT` los fotogramas en cada estado (`runtime_elevated`, `runtime_critical`) y los aplazamientos efectivos (`runtime_deferrals`). Un GC reciente puede producir un aplazamiento en estado nominal. Sin el proveedor, los tres contadores permanecen a cero.

**Colisiones de partículas.** En Intel Mesa ANV, el cliente comprueba el espacio que recorre la caja de cada partícula. Usa la ruta rápida solo si el recorrido ocupa como máximo dos celdas por eje, cruza aire con forma de colisión vacía y no hay formas salientes ni pistones móviles que puedan interferir desde los bloques vecinos. Si falta un chunk, hay otras formas o existe alguna duda, Minecraft calcula la colisión. El cliente conserva la trayectoria, la gravedad y la cantidad de partículas. La auditoría compara los desplazamientos con los de Minecraft y registra `sweep_checks` y `mismatches`.

**Niveles de textura.** El ajuste de resplandor y TAA también controla dos programas de cálculo de color R11G11B10 de Iris 1.12.3 en Mesa ANV. Se comprueba la huella completa del programa. La reducción de un nivel con dimensiones pares reparte las mismas cuatro muestras por píxel entre los hilos del grupo. Para anchos impares y alturas pares se calculan los pesos de las seis muestras directamente. Se conservan la cadena de niveles que usa la exposición, los formatos, la sincronización y los cálculos originales para los demás casos. Los mensajes `ANV color mip applied (even)` y `ANV color mip applied (area)` indican que Iris compiló las variantes. El cambio puede aplicarse a otros packs que utilicen estos mismos programas internos de Iris. Se desactiva junto con el resplandor y TAA mediante `override.ANV_BLOOM=false` y un reinicio.

En Minecraft 26.3, el plan de partículas ambientales reconoce la capa única de bioma del juego. Al preparar el plan comprueba el atributo y recupera el gestor de biomas que usa la capa. Si no puede verificar ambos, conserva la consulta de Minecraft. La ruta rápida pasa las coordenadas directamente sin construir un vector para el centro del bloque. Conserva los modificadores de bioma, la lista de partículas y las decisiones aleatorias. El registro indica `Ambient biome coordinates active` al activar la optimización.

Para desactivar el plan ambiental, la comprobación de trayectos y la creación diferida de formas de colisión, cierra el cliente, guarda `override.AMBIENT_PLAN=false` en `config/sodium-intel.properties` y reinicia. El mod mantiene el recolector y los parámetros de Java del perfil.

En Intel Mesa ANV, con Iris 1.12.3 y MakeUp 9.6b Bajo, el terreno reutiliza el giro de las cuatro muestras de sombra. La vegetación conserva el desplazamiento original donde el peso del viento es distinto de cero. El cambio se limita a tres programas identificados por su huella. Para desactivar también las optimizaciones anteriores de terreno, usa `override.ANV_TERRAIN=false`.

En el hilo de renderizado, el iterador de colisiones crea la forma de la caja solo al comprobar bloques parciales. El servidor conserva el cálculo original. Para desactivar este cambio junto con el plan de partículas de Alpha.16 usa `override.AMBIENT_PLAN=false`. Cierra el juego antes de editar la configuración y reinicia después. El mod no selecciona el recolector de Java.

**Resplandor y TAA de MakeUp** se activa en Mesa ANV para los programas reconocidos de MakeUp Ultra Fast 9.6b Bajo con Iris 1.12.3. Si el dispositivo permite intercambio de datos en grupos de cuatro fragmentos, se distribuyen doce muestras de resplandor entre los cuatro píxeles de cada grupo de 2 × 2. El color base y el historial se calculan por píxel. Puede cambiar el grano en zonas brillantes. Sin esa capacidad se mantiene el resplandor de Alpha.18. El TAA lee los ocho vecinos por índice de textura y conserva la reproyección y las máscaras.

**Oclusión ambiental de MakeUp** reutiliza la profundidad central y conserva los ángulos originales de las cinco parejas de muestras. El patrón de ruido conserva la semilla móvil de Alpha.18.

Para recuperar el muestreo de Alpha.16, desactiva ambos ajustes en **Opciones de vídeo → Intel** y reinicia. También puedes cerrar el juego y guardar estas dos líneas en `config/sodium-intel.properties`.

```properties
override.ANV_BLOOM=false
override.ANV_DBAO=false
```

Para volver a los valores predeterminados elige **Según perfil** y reinicia. En el registro, busca `ANV Low bloom applied`, `ANV Low TAA applied` y `ANV Low ambient applied` para confirmar las transformaciones de MakeUp Bajo.

### Opciones incorporadas en Alpha.16

En Intel Mesa ANV, Alpha.16 activó seis opciones adicionales. `AMBIENT_PLAN` simplifica la consulta de partículas ambientales y `COMPACT_FOREST` compacta la visibilidad de emergencia de Sodium. Para Iris 1.12.3, `IRIS_VIEWS` reduce colecciones temporales, `EXTENDED_SHADER` reutiliza la preparación de recursos de cada variante, `DRAW_UNIFORMS` selecciona los campos activos y `BINDING_PLAN` reutiliza el plan de enlace de Vulkan. Los recursos se resuelven en cada dibujo. Windows mantiene sus valores anteriores.

Para volver a los valores de Alpha.15 después de desactivar los dos cambios de Alpha.17 en un perfil automático, cierra el juego, guarda una copia de `config/sodium-intel.properties`, establece estas líneas y reinicia. Elimina las seis claves para recuperar los valores de Alpha.16.

```properties
override.AMBIENT_PLAN=false
override.IRIS_VIEWS=false
override.EXTENDED_SHADER=false
override.DRAW_UNIFORMS=false
override.BINDING_PLAN=false
override.COMPACT_FOREST=false
```

En **Opciones de vídeo → Intel**, elige **Automático** y deja las opciones individuales en **Según perfil** para empezar. **Activado** y **Desactivado** conservan su valor al cambiar de perfil. Reinicia Minecraft tras cambiar el perfil o cualquiera de las opciones individuales. Los ajustes generales de terreno e hilos se aplican al recargar el renderizador.

Automático selecciona los mixins según la plataforma antes de abrir Vulkan. El dispositivo real puede restringir esos permisos. Forzar Windows en Mesa deja desactivada la cola de destrucción de WDDM y puede activar rutas costosas. Windows conserva la selección anterior. Con Sodium 0.9.4 e Iris 1.12.3 compatibles, Mesa ANV carga doce mixins de forma predeterminada, incluidos los cuatro comunes. Con Continuity 3.0.1+26.3, ETF y EMF añade cuatro interceptores para texturas conectadas. El ahorro de GPU está apagado por defecto.

| Opción | Cuándo trabaja | Cómo comprobarla |
|---|---|---|
| `ANV_GPU_ECO` | Solo al elegir **Activado** en Ahorro de GPU. Apunta al doble de los Hz de pantalla al jugar sin límite ni VSync. | `/sodiumintel status` muestra cuántos cuadros limitó en la sesión. |
| `ANV_PATRIX_CTM` | Agrupa las reglas de Patrix y packs compatibles por textura al recargar. | Busca `Patrix CTM indexed` en el registro. |
| `ANV_ASYNC_CULLING` | Compacta la visibilidad calculada por Sodium 0.9.4. Reutiliza espacio por hilo durante el recorrido original sin compartir resultados entre cuadros. | Con diagnóstico, busca `ANV async visibility created`, `ANV compact portal created` y `ANV native traversal reused`. |
| `ANV_INPUT_PACING` | En un mundo, con FPS ilimitados, VSync apagado y margen repetido en el envío Vulkan. Cede parte de ese tiempo antes de leer los eventos de SDL. | `/sodiumintel status` muestra el número de cuadros ajustados y la espera media en microsegundos durante la sesión. |
| `ANV_SODIUM_TERRAIN` | Terreno de Sodium 0.9.4 sin un pack activo. Respeta el filtro y solo salta la niebla cuando su contribución y el fundido son cero. Conserva el camino de RGSS. | Con diagnóstico, busca `ANV Sodium resource verified` para los dos archivos y `ANV Sodium terrain applied`. |
| `ANV_TERRAIN` | MakeUp 9.6b Bajo, Equilibrado y el personalizado compatible. Descarta antes los fragmentos transparentes y mantiene las cuatro muestras de sombra. | Busca `ANV terrain applied` y el nombre del perfil. |
| `ANV_SUN_RAYS` | MakeUp 9.6b Bajo, Equilibrado y Medio. Evita cuatro lecturas de profundidad si su peso es cero o llueve al máximo. Conserva el muestreo original con varios niveles. | Busca `ANV MakeUp sun rays applied`. |
| `COMPOSITE_ELISION` | Omite dos pasadas cuando Iris demuestra que la pareja conserva el resultado. Se aplica al personalizado compatible. | Busca `Elided proven identity composite pass pair`. |

La línea `Driver configured=` de `logs/latest.log` indica los permisos. La coincidencia de cada programa se verifica al compilar. Para el diagnóstico adicional de Sodium y entrada inicia una vez con `-Dsodiumintel.anv_trace=true`. Un contador a cero es normal con VSync, límite de FPS, menús o una GPU que ya termina a tiempo.

La visibilidad compacta se limita a la jerarquía de dos árboles de Sodium compatible con la altura del mundo y a una distancia de construcción de hasta 288 bloques. Cada hilo compara las columnas inmutables con las de su recorrido anterior. Si el origen y el ancho coinciden, una operación XOR identifica las secciones que cambiaron. Solo se actualizan sus bits y los niveles superiores que pasan de vacíos a ocupados o viceversa. Sodium sigue comprobando la cámara y la distancia en cada recorrido. Las escrituras fuera de la zona compacta, los parches y las operaciones personalizadas recuperan la estructura original. `COMPACT_FOREST` controla solo la ruta de emergencia. El argumento de Java `-Dsodiumintel.disableCompactForest=true` desactiva ambas rutas al arrancar.

La estimación de entrada requiere seis fotogramas previos con un único envío reconocible. Usa el menor margen reciente, reserva tiempo de CPU y limita el presupuesto base al 62,5 % del último cuadro y a 21 ms. Si el margen mínimo supera 19 ms y el cuadro dura más de 24 ms, adelanta hasta 2 ms adicionales de esa espera, con topes de 23 ms y 68,75 % del cuadro. Aumenta de forma gradual y se reduce de inmediato. Se retira si durante dos cuadros seguidos el tiempo fuera de las esperas alcanza 12 ms y supera el tiempo de espera. Se reinicia al perder margen, ante pausas largas, al salir del mundo o si la espera excede su objetivo en más de 1 ms. El hilo puede despertarse tarde por el planificador o por una pausa de Java. No hay espera activa ni consultas adicionales a Vulkan. Se conservan las barreras, semáforos, límites de tiempo y orden de presentación del juego. El mod no escribe en el controlador ni en el kernel.

### Ahorro de GPU

Si prefieres los FPS libres, deja **Ahorro de GPU** en **Según perfil**. Al activarlo con una pantalla de 60 Hz, el objetivo es aproximadamente 120 FPS. En una pantalla de 75 Hz son unos 150 FPS. Se consulta el modo de pantalla cada dos segundos. Si falta el dato, el mod deja de limitar. Con VSync, un límite del juego, en pausa, en menús o al cargar, el control cede el paso a Minecraft. Si el renderizado ya tarda más que el presupuesto, el ahorro no solicita ninguna pausa.

El límite y la lectura adaptativa comparten una sola espera antes de leer los eventos. El tiempo añadido por el ahorro queda fuera de las predicciones de la GPU. Este modo puede aumentar el tiempo entre el movimiento y la imagen. Las métricas DRM miden actividad del motor gráfico y la frecuencia ayuda a interpretarla. Para medir vatios o energía hace falta un contador de energía.

### Texturas conectadas de Patrix

Con un índice activo, Alpha.24 reutiliza hasta 64 sprites por transformación de Continuity. Cada búsqueda recalcula el centro UV de los cuatro vértices y comprueba los bits completos de ambas coordenadas. Las colisiones solo sustituyen una entrada. Cada transformación local al hilo obtiene su propia tabla y conserva únicamente un índice y una marca de generación. Se vacía la tabla al cambiar de buscador de Fabric. La recarga de recursos sustituye el conjunto de tablas, incluso para trabajadores inactivos. A partir de la transformación 33 se delega al buscador original. Solo se admite `fabric-renderer-api-v1` 17.0.23+79385d0b5d para esta mejora. El argumento `-Dsodiumintel.disable_ctm_sprites=true` la desactiva.

Cada contexto de procesamiento de Continuity 3.0.1 puede reutilizar el orden de claves de reinicio. Se vuelve a leer al cambiar el número de registros y se ejecuta el reinicio de Continuity para cada clave. `-Dsodiumintel.disable_ctm_reset=true` conserva el recorrido anterior. Para comprobar identidades de sprites y contar operaciones, usar `-Dsodiumintel.verify_ctm=true` en una sesión de diagnóstico separada. Los tres argumentos requieren reiniciar.

El ensayo usa [Patrix 32x Basic 93 para 26.3](https://modrinth.com/resourcepack/patrix-32x/version/V9k0Ak3w) con los [complementos para Fabric indicados por el autor](https://modrinth.com/resourcepack/patrix-32x). En el cliente de prueba se usaron Continuity 3.0.1+26.3, Entity Texture Features 7.2.11 y Entity Model Features 3.3.17. Son independientes de Companion y no se incluyen en la distribución. Para las funciones de material del pack, el autor recomienda un shader con LabPBR.

La optimización se aplica únicamente a reglas `.properties` en `assets/minecraft/optifine/ctm/` de packs locales. Reconoce el subdirectorio `patrix/` del pack base y de sus capas adicionales. Para admitir otra familia exige, dentro del **mismo pack**, modelos `optifine/cem/*.jem`, variantes `optifine/random/entity/**/*.properties` y mapas normales y especulares `*_n.png` y `*_s.png` en CTM. El nombre del ZIP no da permisos. Si falta una dependencia o cambia la versión de Continuity, se omite la integración.

En cada recarga, el índice guarda por textura únicamente los predicados conocidos con `matchTiles`. Las demás reglas conservan su lugar en todas las listas. Continuity sigue evaluando el bloque, la textura y las pasadas. Se comprueba la identidad de la lista original al consultarla. Al exceder 65.536 texturas o 1.048.576 referencias, se vuelve al recorrido original. El beneficio se concentra en las combinaciones nuevas de bloque y textura durante la construcción de terreno. Las consultas ya resueltas siguen usando la caché de Continuity.

### Ajustes de MakeUp

Con Iris y el juego cerrado, conserva una copia de los ajustes actuales del pack. Si quieres probar otro perfil, copia **uno** de estos archivos junto al ZIP con el nombre completo del ZIP seguido de `.txt`, por ejemplo `shaderpacks/MakeUp-UltraFast-9.6b.zip.txt`. El menú del pack puede agrupar los tres últimos como *Custom*. Restaura tu copia para volver a los ajustes anteriores.

- [Bajo](anv-low.txt) reproduce la configuración Low de la prueba. Mantiene el suavizado temporal selectivo, el brillo y las sombras.
- [Equilibrado](anv-balanced.txt) conserva sombras y suavizado temporal, reduce pasos de oclusión y nubes, cambia reflejos, desactiva el brillo difuso y el suavizado selectivo. Puede suavizar más la imagen en movimiento.
- [Fluido](anv-fluid.txt) combina las sombras y el suavizado temporal con los efectos reducidos de Personalizado. Desactiva el suavizado selectivo, las nubes volumétricas y la oclusión ambiental. Puede dejar estelas en movimiento.
- [Personalizado](anv-preset.txt) parte de Shadowless Low y activa las sombras. Reduce más efectos y desactiva el suavizado. Es el preset utilizado en Alpha.13.

Los perfiles cambian la calidad visual de forma independiente al mod. Los nuevos ajustes de Mesa se limitan a programas comprobados por su contenido. Modificar un pack o sus opciones puede desactivar una optimización.

### Aislar una opción o volver atrás

Para aislar la composición en una configuración limpia, cierra el juego, guarda una copia de `config/sodium-intel.properties` y prueba estos valores.

```properties
driverProfile=LINUX_ANV
stagingAwareScheduling=true
integratedWorkerHeadroom=false
override.COMPOSITE_ELISION=true
override.ANV_TERRAIN=false
override.ANV_SUN_RAYS=false
override.ANV_BLOOM=false
override.ANV_DBAO=false
override.ANV_CLOUDS=false
override.ANV_SODIUM_TERRAIN=false
override.ANV_INPUT_PACING=false
override.ANV_ASYNC_CULLING=false
override.AMBIENT_PLAN=false
override.IRIS_VIEWS=false
override.EXTENDED_SHADER=false
override.DRAW_UNIFORMS=false
override.BINDING_PLAN=false
override.COMPACT_FOREST=false
override.ANV_PATRIX_CTM=false
override.ANV_GPU_ECO=false
```

Desactiva también `COMPOSITE_ELISION` para usar solo los cuatro mixins comunes. Elimina la línea de una opción para devolverla a su perfil. Desde Alpha.12, `FACE_CULLING_CACHE` reconoce el alias anterior `FACE_CACHE` y la clave nueva tiene prioridad. `COMPACT_FOREST` requiere Sodium 0.9.4. `MESH_MEMORY` controla la reserva reducida con la optimización general de terreno activa. Las variantes de viento, sombras y prepasada requieren `MAKEUP_LIGHT_WIND`. Para grabar cuadros desde el juego, arranca con `-Dsodiumintel.capture=true` y usa `/sodiumintel capture start 60`.

## 4. Revisar los tirones durante una partida en Linux

La utilidad opcional `observar.py` funciona con Python 3.10 o posterior, sin instalar dependencias. Deja junto a ella `anv_report.py` y `anv_sensors.py`, ya incluidos. Con un mundo abierto, ejecuta lo siguiente desde la carpeta de la entrega o desde `Codigo`. Vuelve a la partida durante la medición.

```bash
python -B observar.py --segundos 45
```

Si hay varios clientes, usa `--pid` con el número que muestra el programa para elegir uno. Con `--csv partida.csv` guarda un archivo nuevo con los intervalos relativos de aproximadamente un segundo. Por defecto solo muestra el resumen en la terminal. El observador busca procesos de Java del usuario actual por los nombres de sus hilos y por la presencia de archivos del juego. No lee los argumentos de lanzamiento ni el contenido de los registros de Minecraft. No cambia prioridades ni necesita permisos de administrador.

- Un pico de **espera de CPU** junto con mucha **carga ajena** indica que el hilo de renderizado estaba listo y tuvo que esperar al planificador. Repite la misma escena cuando termine la otra carga para comprobar si mejoran los tirones.
- Si el motor de renderizado del cliente se mantiene muy ocupado y apenas hay cola de CPU, compara Bajo y Equilibrado en la misma escena. El contador de GPU puede no estar disponible en todos los controladores.
- **Sin dato** significa que Linux no expuso el contador al observador. El muestreo no cambia las opciones del juego ni mide FPS o latencia física. Cierra la partida o pulsa Ctrl+C para interrumpirlo.

### Comprobar mensajes de la pantalla Intel

En Linux con i915 y el diario de systemd se puede añadir una comprobación opcional al terminar el muestreo.

```bash
python -B observar.py --segundos 45 --i915 --csv partida.csv
```

- `i915_display` cuenta los mensajes que indican un cambio del contador de refresco durante una actualización atómica de pantalla. El [código de i915](https://codebrowser.dev/linux/linux/drivers/gpu/drm/i915/display/intel_crtc.c.html#743) comprueba ese contador antes y después de la actualización.
- `i915_recovery` cuenta mensajes que mencionan bloqueo o recuperación del controlador. Varios mensajes pueden proceder de un solo incidente.
- El observador usa `journalctl` con filtros de kernel y del arranque actual. Solo guarda recuentos por intervalo. `Sin dato` indica que no se pudo verificar la inicialización de i915 entre los últimos 512 registros coincidentes. El resto de los contadores sigue funcionando.
- Se compara la [hora monotónica de recepción en el diario](https://www.freedesktop.org/software/systemd/man/latest/systemd.journal-fields.html#__MONOTONIC_TIMESTAMP=) con el inicio y final de cada intervalo. El diario puede llegar con retraso o perder mensajes. La pantalla es compartida por todo el escritorio. Una coincidencia con un tirón tampoco identifica a Minecraft como causa.

## 5. Reproducir las pruebas en Mesa ANV

Abre una terminal en el proyecto Gradle con JDK 25 y dependencias disponibles en la caché local. Para compilar sin conexión con una copia local de Continuity puedes definir `ORG_GRADLE_PROJECT_continuity_jar` con la ruta absoluta del JAR. El cliente de medición reutiliza `build/.anv-client/vulkan`. Las pruebas de compatibilidad sin cronómetro mantienen `build/client-test/vulkan`. Ejecuta una pasada a la vez para conservar la misma caché y evitar colisiones. Cada medición genera un mundo desechable. Elige etiquetas nuevas para cada intento.

El directorio de ejecución de las mediciones y el laboratorio del ejemplo tienen un nombre que empieza por punto. Esto evita que se indexen los registros y los mundos temporales en equipos que omiten las carpetas ocultas. En KDE puedes consultar el ajuste con `balooctl6 config list hidden`. No hace falta cambiarlo. Si tu [índice de KDE](https://api.kde.org/baloo-indexerconfig.html) incluye las carpetas ocultas, elige un directorio de pruebas que ya esté excluido. Esta separación afecta al cliente de pruebas. No cambia la carpeta de tu instancia de PrismLauncher.

Crea `../.anv-laboratorio`. Para las escenas con shaders, pon allí tu copia de `MakeUp-UltraFast-9.6b.zip` con SHA-256 `c5c864c7865e5161e6dcd806f18b430fe94be5c9611a3f96644eb475f1454206`. Para `custom`, copia también `anv-preset.txt` con el nombre `MakeUp-UltraFast-9.6b.zip.txt`. Los otros perfiles se preparan en la carpeta de cada pasada.

```bash
./gradlew --offline build gametestClasses
python -B -m unittest test_anv_bench test_anv_report test_observar test_tramos test_giros
python -B anv_bench.py ../.anv-laboratorio --desktop --distance 6 --scene bare --sweep --updates --warmup 30 --seconds 40 Sin1:AUTO
python -B anv_bench.py ../.anv-laboratorio --desktop --distance 6 --scene low --motion --warmup 30 --seconds 40 Giro1:AUTO
python -B giros.py ../.anv-laboratorio/runs/Giro1
python -B anv_bench.py ../.anv-laboratorio --desktop --distance 6 --scene low --warmup 30 --seconds 40 Low1:AUTO
python -B anv_report.py ../.anv-laboratorio/runs/Sin1 ../.anv-laboratorio/runs/Low1 > resumen.csv
```

- `--desktop` usa una ventana de 1366 × 768, escala de interfaz 2, nubes detalladas, mipmaps 4, filtro NONE y memoria de Java de 512 a 4096 MiB solo en este cliente. `--distance 6` fija seis chunks. `--cap 260` representa FPS ilimitados. Para verificar los límites prueba `--cap 60` o `--vsync`.
- `--scene bare` mantiene Iris instalado con el pack apagado. `sodium` omite Iris. También están disponibles `low`, `balanced`, `fluid`, `custom`, `medium` y `shadowless_low`.
- `--seconds` acepta entre 5 y 300 segundos. El cliente reserva los contadores antes de medir. Hasta 80 segundos caben 65.536 cuadros. En las pruebas más largas se reservan 800 cuadros por segundo. Si se supera la capacidad, la ejecución se detiene sin recortar datos. Para reproducir la serie de cinco minutos, añade `--seconds 300 --warmup 30 --sweep --updates`.
- `--motion` programa giros sintéticos alternos de 12 unidades horizontales en el cliente de prueba. Los entrega a `MouseHandler.onMove` al volver de la primera lectura de eventos que permite atenderlos. Comprueba el giro del jugador y la orientación que recibe `LevelRenderer.render` en ese mismo cuadro. El archivo `motion.csv` asocia cada giro con una fila de `timing.csv` contando desde 1. Los tiempos en nanosegundos parten del inicio del registro. No envía eventos al escritorio ni mide el ratón físico, el compositor o el monitor. Es incompatible con `--sweep` y con las comprobaciones sin cronómetro.
- Desde Alpha.15, `--motion` guarda también `queue.csv`. Registra el retorno del envío a la cola y comprueba en el mismo codificador la confirmación del índice al enviar el cuadro siguiente. Esa confirmación incluye la espera hasta la siguiente consulta del juego. Es una cota superior de finalización, sin medir la pantalla. `giros.py` comprueba el orden y descarta el último cuadro sin sucesor para estas métricas.
- Para aislar el ahorro, compara `Libre:AUTO Eco:AUTO,ANV_GPU_ECO` con `--scene bare --motion`. `eco.csv` separa los cuadros limitados del contador de lectura adaptativa.
- Para aislar Patrix, usa `--patrix-dir ruta/local --scene bare --sweep --updates SinIndice:AUTO,-ANV_PATRIX_CTM ConIndice:AUTO`. El directorio local debe contener exclusivamente como entradas de prueba el ZIP Basic y los tres JAR identificados por nombre y SHA-256 en `PATRIX_FILES` de `anv_bench.py`. Se usan en `build/.anv-patrix/vulkan`. `ctm.csv` cuenta consultas de la recarga actual y `ctm_probe.csv` mide aparte el método de Continuity sin su caché tras contrastar las listas con el recorrido completo.
- `--sweep` recorre un arco de ±32° cada ocho segundos. `--updates` alterna vidrio y madera en ocho secciones cada cinco ticks del servidor y comprueba el estado final en el cliente.
- Para comparar binarios, añade `--reference ruta/alpha14.jar --candidate ruta/alpha15.jar` y usa etiquetas como `R1:REF C1:AUTO C2:AUTO R2:REF`. Usa `--config ruta/prueba.properties` para ensayar las mismas opciones en ambos. `--fabric-api ruta/fabric-api.jar` sustituye los módulos de ejecución en el cliente de pruebas. Los dos auxiliares de GameTest se mantienen en la versión de compilación.
- `A` omite Companion, `C` deja las opciones por defecto de Mesa apagadas y `AUTO,-ANV_INPUT_PACING` desactiva solo esa opción. `?AUTO` comprueba la carga sin medir. `+AUTO --passes` activa perfiles por pasada. `--jfr` registra muestras de CPU y asignaciones del cliente. `--audit` comprueba las consultas y los niveles del árbol de visibilidad completo contra Sodium. Reserva estas tres últimas modalidades para diagnóstico.
- Para detectar interferencias breves, compara la media de núcleos ocupados por otros procesos (`other_cpu_cores`) con el máximo entre dos lecturas consecutivas (`peak_other_cores`). `over2cores_s` suma el tiempo en intervalos con más de dos núcleos externos. `slow1_over2cores` cuenta cuántos cuadros del 1 % más lento empezaron en esos intervalos. El denominador `slow1_sampled` solo incluye cuadros lentos con cobertura de los contadores. Estas métricas no se usan para quitar cuadros del informe.
- `--gc default` mantiene el recolector de la JVM. Para ensayos separados, `--gc g1-16` usa G1 con un objetivo de 16 ms y `--gc zgc` selecciona ZGC. Con `--desktop`, `--gc g1-12` selecciona G1 con objetivo de 12 ms y 1536 MiB de montón inicial. `--gc g1-code` añade la reserva de 512 MiB de caché de código. `--gc g1-code-ci2` añade el límite de dos compiladores. El registro permite verificar el recolector, los tamaños del montón y los parámetros de la caché, pausa y compilación de este último perfil. Cada modo de prueba solo cambia el cliente aislado de Gradle. Compara siempre el mismo perfil con los mismos ajustes gráficos.
- `allocations.csv` anota el incremento de bytes asignados en el montón de Java por el hilo de renderizado y el de visibilidad de Sodium durante la medición. El informe suma ambos y divide por los cuadros medidos. El resultado no representa la RAM retenida, la VRAM ni todas las asignaciones del proceso.
- `--results` elige el destino de los registros. Las métricas salen de `timing.csv`, `pacing.csv` y los contadores disponibles en Linux. `anv_report.py` conserva todos los cuadros, calcula el 1 % más lento y señala las coincidencias con pausas de Java. La duración entre la lectura de eventos y el retorno de `present` termina en el cliente. El modelo de llegada uniforme suma la espera hasta la siguiente lectura y pondera los intervalos por su duración. Los percentiles estimados 95 y 99 integran toda la distribución de esperas dentro de esos intervalos. Ninguna de las dos medidas incluye el barrido físico de pantalla.
