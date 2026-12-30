# Roadmap maestro

## Política operativa
PAPER continuo es el objetivo de configuración, no una afirmación de que el runtime actual esté ejecutándose de forma continua. Todos los deportes y mercados son el alcance funcional, pero una oportunidad solo podrá evaluarse si dispone de datos válidos y un modelo elegible. Todas las notificaciones estarán habilitadas. LIVE permanece bloqueado; no se ejecutará dinero real.

## P0 — Fundamentos y calidad de ingeniería
- [x] Repositorio, workspace Rust, app Android Compose, paquete Python y definición CI.
- [ ] CI completamente verde para el último commit; validar Rust, Python, Room y empaquetado JNI Android.
- [ ] Confirmar lint Python y conseguir CI completamente verde.
- [ ] Añadir wrapper Gradle reproducible y controles de dependencias/seguridad.

## P1 — Núcleo cuantitativo
- [x] Validación de cuotas decimales, probabilidad implícita, overround y no-vig proporcional.
- [x] EV bruto/neto, probabilidad conservadora y gates de Kelly fraccional.
- [ ] Ampliar pruebas de propiedades, redondeo, odds inválidas, mercados incompletos y no-vig alternativo.
- [x] Primitiva Rust de edge conservador con incertidumbre y controles de frescura/identidad; falta validación con datos deportivos.

## P2 — Risk Engine y portfolio
- [x] Primitivas iniciales de exposición, stake y límites.
- [ ] Límites por evento, mercado, deporte, bookmaker y ventana temporal.
- [x] Guard de drawdown peak-to-current con validación de equity y umbral; circuit breaker determinista.
- [x] Límites de exposición por grupos de riesgo explícitos; el motor no infiere correlaciones.
- [ ] Catálogo/versionado de buckets y límites de concentración multi-bucket.
- [x] Límites por ventana temporal, pérdida realizada acumulada y rachas mediante snapshot validado; snapshots obsoletos bloquean nuevas apuestas.
- [ ] Política persistente de reset/rearme manual del circuit breaker.
- [ ] Pruebas de concurrencia, límites acumulados y escenarios extremos.

## P3 — Persistencia, ledger y reconciliación
- [x] Room schema v1, DAO y transacciones para catálogo deportivo, eventos, mercados, cuotas actuales, snapshots y estado de sincronización.
- [x] Idempotencia de snapshots por contenido y hora de captura; cuotas actuales con clave estable por selección.
- [ ] Ledger append-only, idempotencia durable y atomicidad stake/liquidación.
- [ ] Reconciliación de balance, estados huérfanos y recuperación tras cierre abrupto.

## P4 — Ingesta y normalización deportiva
- [ ] Contrato provider-neutral, adaptadores autorizados y trazabilidad de origen.
- [x] Contrato de observaciones temporales y diagnóstico as-of (validador Python inicial implementado).
- [x] Bwin Sports API V2 read-only client en Python y Android, con autorización explícita y credenciales cifradas en Android Keystore.
- [x] Sincronización manual y periódica de deportes, eventos, mercados y selecciones con cuota, persistida en Room; WorkManager no es tiempo real.
- [ ] Prueba de canary real con partner AccessId/AccessIdToken.
- [ ] Registro de fuentes por deporte/competición con cobertura, cuotas, licencias y frescura.
- [ ] Normalización completa de deportes, competiciones, eventos, participantes y mercados.
- [x] Captura persistente de cuotas actuales y snapshots de observación con hora de recepción; timestamp del proveedor opcional solo si existe campo explícito timestampMs/lastUpdateMs.
- [x] WorkManager periódico con restricciones de red, backoff y cursor de paginación persistido por deporte.
- [ ] Medición operativa de latencia y cobertura con cuenta Bwin autorizada.
- [ ] Evaluación de viabilidad Bwin; no scraping ni automatización no autorizada.

## P5 — Modelos y Value Engine
- [ ] Baselines por deporte/mercado y modelos predictivos versionados.
- [x] Estrategia competitiva con evaluación conservadora y ranking por net EV (primitiva Rust inicial implementada).
- [x] Métricas Brier, log loss, bins de calibración y ECE.
- [ ] Calibración entrenada, incertidumbre predictiva y detección de drift con datos reales.
- [ ] Registro persistente de predicción con snapshot de datos, modelo y cuota usados.

## P6 — PAPER end-to-end
- [x] Gate Android de calidad de cuota: identidad, odds, suspensión, timestamps futuros y frescura.
- [x] Contrato JSON versionado y puente JNI Rust↔Kotlin para invocar Strategy/Value/Risk; pendiente integrar registry de modelos y ledger PAPER persistente.
- [ ] Máquina de estados oportunidad → evaluación → autorización → apuesta simulada → liquidación.
- [ ] Reglas de rechazo, expiración, cuotas cambiadas y eventos cancelados/void.
- [ ] Persistencia, notificaciones, ledger y reconciliación integrados.
- [ ] Pruebas end-to-end deterministas con fixtures sintéticos etiquetados.

## P7 — Learner y validación cuantitativa
- [x] Métricas de Brier, log loss y ECE con validación de entradas.
- [x] Evaluación segmentada por deporte, mercado, modelo y versión.
- [x] Gate de calidad con muestra mínima, calibración y bootstrap de yield neto.
- [x] Comparación paired OOS de challenger/incumbent con cohorte y outcomes idénticos.
- [x] Revisión de decisiones cerradas integrada en el dataset; no reconciliadas excluidas del aprendizaje.
- [ ] Walk-forward/OOS completo, CLV y análisis por segmento sobre datos reales.
- [ ] Detección de drift, promoción conectada a un registry persistente y rollback.
- [ ] Evitar leakage, selección retrospectiva, survivorship bias y feedback loops en pipelines productivos.

## P8 — Runtime Android e integración
- [x] Shell nativo Compose.
- [x] Ingesta Bwin persistente con WorkManager periódico (mínimo 15 minutos), ejecución única manual, restricciones de conectividad y backoff.
- [x] Estado de paginación persistido por deporte; reanudación de páginas incompletas tras reinicio/proceso eliminado.
- [ ] Sesión de ingesta de baja latencia en primer plano mediante foreground service, sujeta a restricciones Android y autorización del usuario.
- [x] FFI Rust↔Kotlin con contrato JSON, JNI, compilación nativa arm64-v8a/x86_64 y tests Rust; falta smoke test en dispositivo.
- [ ] Recuperación tras reinicio, conectividad intermitente y procesos eliminados.
- [x] Integración Rust↔Kotlin mediante FFI con contrato y evaluación Rust; falta su conexión a un modelo validado y al ciclo PAPER duradero.
- [ ] Dashboard de oportunidades, apuestas PAPER, balance, rendimiento, ajustes y notificaciones.

## P9 — Validación competitiva y LIVE readiness
- [ ] Backtesting reproducible con costes, límites y cuotas realmente disponibles.
- [ ] Evidencia OOS suficiente por deporte/mercado y estabilidad neta tras costes.
- [ ] Auditoría de seguridad, permisos, límites operativos y reconciliación.
- [ ] LIVE solo tras autorización expresa y cumplimiento independiente de todos los gates.

## Orden de ejecución
Cerrar P0/CI y verificar empaquetado JNI; construir registry de modelos y predicciones versionadas; después integrar reserva transaccional, ledger y ciclo PAPER. La ingesta Bwin permanece bloqueada a una autorización de partner verificable. No se habilitará LIVE por completar tareas de desarrollo: requiere evidencia cuantitativa y operativa independiente.
