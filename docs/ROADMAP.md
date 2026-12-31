# Roadmap maestro

## Política operativa
LIVE con ejecución manual es el único modo operativo visible: SportsPilot recomienda y el usuario coloca las apuestas en Bwin. No existe colocación automática. Los componentes PAPER/shadow se conservan únicamente como infraestructura interna de investigación, pruebas y reconciliación. El bankroll introducido es el saldo completo de Bwin y gobierna el Risk Engine. No se mostrarán recomendaciones hasta disponer de datos Bwin autorizados, cuotas frescas y modelos aprobados.

## P0 — Fundamentos y calidad de ingeniería
- [x] Repositorio, workspace Rust, app Android Compose, paquete Python y definición CI.
- [ ] CI completamente verde para el último commit; validar Rust, Python, Room, migraciones y empaquetado JNI Android.
- [ ] Confirmar lint Python y conseguir CI completamente verde.
- [ ] Añadir wrapper Gradle reproducible y controles de dependencias/seguridad.

## P1 — Núcleo cuantitativo
- [x] Validación de cuotas decimales, probabilidad implícita, overround y no-vig proporcional.
- [x] EV bruto/neto, probabilidad conservadora y gates de Kelly fraccional.
- [x] No-vig proporcional, power y Shin con tests de normalización y entradas inválidas; ampliar pruebas de propiedades y mercados incompletos.
- [x] Primitiva Rust de edge conservador con incertidumbre y controles de frescura/identidad; falta validación con datos deportivos.

## P2 — Risk Engine y portfolio
- [x] Primitivas iniciales de exposición, stake y límites.
- [x] Límites transaccionales por evento, mercado, deporte, bookmaker, grupo de riesgo y exposición total en el ledger LIVE manual; posiciones antiguas sin dimensión se imputan a un bucket desconocido conservador.
- [x] Stop-loss conservador: pérdida realizada + stake propuesto no puede exceder 3 % de equity en 24 h ni 6 % en 7 días; cuatro pérdidas consecutivas bloquean nuevas apuestas.
- [ ] Parametrización y revisión de límites por perfil, sin permitir relajación automática ni cambiar límites por aprendizaje.
- [x] Guard de drawdown peak-to-current con validación de equity y umbral; circuit breaker determinista.
- [x] Límites de exposición por grupos de riesgo explícitos; el motor no infiere correlaciones.
- [ ] Catálogo/versionado de buckets y límites de concentración multi-bucket.
- [x] Límites por ventana temporal, pérdida realizada acumulada y rachas mediante snapshot validado; snapshots obsoletos bloquean nuevas apuestas.
- [ ] Política persistente de reset/rearme manual del circuit breaker.
- [x] Circuit breaker determinista por racha, drawdown intradía/semanal, error de feed y discrepancia de saldo; [ ] persistencia, rearme manual y pruebas de concurrencia.

## P3 — Persistencia, ledger, bankroll y reconciliación
- [x] Room schema v1, DAO y transacciones para catálogo deportivo, eventos, mercados, cuotas actuales, snapshots y estado de sincronización.
- [x] Room schema v2 y migración 1→2 para registro de modelos y predicciones.
- [x] Idempotencia de snapshots por contenido y hora de captura; cuotas actuales con clave estable por selección.
- [x] Persistencia de snapshots de features con payload, fuentes, timestamps as-of y digest SHA-256; predicciones vinculadas por foreign key a modelo/version, snapshot y quote key, con comprobación transaccional.
- [x] Reserva PAPER atómica con débito de stake y exposición persistente.
- [x] Liquidación PAPER atómica para won/lost/void/push, con idempotencia, ledger de retorno y liberación de exposición.
- [x] Reconciliación independiente de balance, stake abierto, liquidaciones, ledger y exposición por dimensión; discrepancias críticas quedan trazadas y bloquean PAPER.
- [ ] Recuperación controlada de estados huérfanos; no se corrigen saldos automáticamente.
- [x] Tests instrumentados Room: migración 3→4 preserva registros legacy; reserva concurrente no supera el límite compartido de grupo de riesgo.
- [ ] Tests instrumentados de migración completa 1→2→3→4, duplicados y liquidaciones con fixtures deterministas.
- [x] Bankroll Bwin completo con baseline, movimientos append-only, ajustes firmados y consulta de balance disponible.
- [x] Stake con Kelly 0,25× y límites por apuesta/evento/deporte/mercado/bookmaker/grupo de riesgo/exposición total, revalidados en transacción Room.
- [x] Límites temporales de pérdidas 24 h/7 días y racha de cuatro pérdidas, comprobados dentro de la transacción de aceptación.
- [ ] Revalidación de cuota Bwin actual dentro de la transacción final; el preflight de repositorio está implementado, falta cerrar atomicidad con el quote actual.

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

## P4.5 — Inteligencia futbolística LaLiga\n- [x] Adaptador Python read-only para football-data.org (clasificación, calendario/resultados y forma reciente as-of), token externo y presupuesto de 10 peticiones/minuto.\n- [ ] Canary real con cuenta gratuita, validación de cobertura/latencia y atribución visible.\n- [ ] Persistencia inmutable de snapshots deportivos y estado de frescura en Room/feature store.\n- [ ] Variables de forma local/visitante, descanso, congestión y fuerza de calendario.\n- [ ] Fuentes autorizadas separadas para lesiones, sanciones, alineaciones confirmadas y estadísticas avanzadas.\n- [ ] Ablation walk-forward de cada grupo de features; ninguna mejora entra al modelo sin evidencia OOS.\n\n## P5 — Modelos y Value Engine
- [ ] Baselines por deporte/mercado y modelos predictivos versionados.
- [x] Estrategia competitiva con evaluación conservadora y ranking por net EV (primitiva Rust inicial implementada).
- [x] Métricas Brier, log loss, bins de calibración y ECE.
- [x] Registro persistente de modelos/versiones, gates OOS, calibración y yield neto; promoción explícita y revocación.
- [x] Persistencia de predicciones con procedencia de modelo y hash del snapshot de features.
- [ ] Generador de predicciones y feature store con datos deportivos autorizados.
- [x] Calibrador Platt con ventana temporal y corte de entrenamiento explícito; [ ] calibración entrenada por segmento, incertidumbre predictiva y detección de drift con datos reales.

## P6 — PAPER end-to-end
- [x] In-play decision policy and Android persistence boundary for timestamped event state, approved in-play model outputs and idempotent position recommendations. Provider live-state adapter, approved in-play models, continuous monitor and cash-out feed remain blockers.
- [x] Primera política Rust de gestión In-Play de posiciones abiertas: añadir exposición limitada, cerrar con cash-out superior al valor esperado de mantener, mantener o suspender ante datos no fiables; falta integración Room/Worker, modelo live validado y adapter de cash-out.
- [x] Gate Android de calidad de cuota: identidad, odds, suspensión, timestamps futuros y frescura.
- [x] Contrato JSON versionado y puente JNI Rust↔Kotlin para invocar Strategy/Value/Risk; gateway resuelve predicción desde el registro aprobado.
- [ ] Máquina de estados oportunidad → evaluación → autorización → apuesta simulada → liquidación.
- [ ] Reserva atómica de portfolio y ledger persistente antes de aceptar apuestas simultáneas.
- [ ] Reglas de rechazo, expiración, cuotas cambiadas y eventos cancelados/void.
- [x] Persistencia de reserva y liquidación PAPER en Room, ledger append-only de stake/retorno y actualización transaccional de exposición.
- [x] Coordinador de ciclo candidato → Rust/Value/Risk → reserva → liquidación verificada → reconciliación.
- [x] Trazabilidad persistente de errores, deduplicación por fingerprint, severidad, reintento, correlación y panel de diagnóstico.
- [ ] Generador de predicciones y adaptador de resultados verificados; hasta entonces no se activa el worker autónomo de apuestas.
- [ ] Pruebas end-to-end deterministas con fixtures sintéticos etiquetados.

## P7 — Learner y validación cuantitativa
- [x] Métricas de Brier, log loss y ECE con validación de entradas.
- [x] Evaluación segmentada por deporte, mercado, modelo y versión.
- [x] Gate de calidad con muestra mínima, calibración y bootstrap de yield neto.
- [x] Comparación paired OOS de challenger/incumbent con cohorte y outcomes idénticos.
- [x] Primitiva CLV respecto a probabilidad justa de cierre y clasificación inicial stale/steam; [x] perfil de latencia p50/p95/p99, stale rate y budget breaches; [ ] walk-forward/OOS completo y CLV por segmento con datos reales.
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

## P6.5 — Ejecución manual auditada (sin LIVE)
- [x] Registro separado de apuestas realmente aceptadas por el usuario, vinculado a una decisión PAPER abierta.
- [x] Gate de cuota mínima y stake máximo autorizado; EV recalculado con cuota aceptada y comisión explícita.
- [x] Persistencia independiente de PAPER, idempotencia por decisión y eventos de auditoría append-only.
- [x] Registro de liquidación manual con resultado y referencia de fuente aportada por el usuario; no altera el ledger ni bankroll PAPER.
- [x] Ledger manual append-only con débito de stake y retorno de liquidación, transacciones Room atómicas y reconciliación de cash-flow.
- [x] Registro idempotente de oportunidades no ejecutadas con motivo y cuota observada opcional.
- [x] Liquidación manual won/lost/void/push y learner observations persistidas para resultados binarios; cohortes aisladas de PAPER.
- [x] Métricas de conversión registrada, slippage, stake abierto/liquidado, P/L neto, ROI realizado y Brier.
- [x] Migración Room 1→2 para ledger, disposiciones y observaciones de aprendizaje.
- [ ] Pruebas instrumentadas de Room real, reinicio de proceso y migración desde una instalación anterior.
- [ ] Sincronización de resultados manuales con Research y validación walk-forward/OOS; no hay promoción automática del modelo.
- [ ] Captura de timestamps de ejecución más precisos y recordatorios de liquidación.

## P9 — Validación competitiva y LIVE readiness
- [x] Contrato preflight de ejecución con re-quote conceptual, deterioro de precio, edad y presupuesto de latencia; [ ] backtesting reproducible con costes, límites y cuotas realmente disponibles.
- [ ] Evidencia OOS suficiente por deporte/mercado y estabilidad neta tras costes.
- [ ] Auditoría de seguridad, permisos, límites operativos y reconciliación.
- [ ] LIVE solo tras autorización expresa y cumplimiento independiente de todos los gates.

## Orden de ejecución
Validar CI y migración Room v2; construir el generador de predicciones/feature store con fuentes autorizadas; después implementar reserva transaccional, ledger y ciclo PAPER. La ingesta Bwin permanece bloqueada a una autorización de partner verificable. La ejecución manual es solo registro posterior a una apuesta realizada por el usuario; no habilita LIVE ni automatiza la casa. No se habilitará LIVE por completar tareas de desarrollo: requiere evidencia cuantitativa y operativa independiente.


## Integración del circuito de datos y edge (31 Dec 2026)

- [x] Contrato común de observación de mercado entre Python y Rust FFI.
- [x] Adaptador Android The Odds API EU 1X2 multi-bookmaker con captura de timestamp del mercado y recepción separada.
- [x] Matching canónico estricto contra fixtures Bwin y mapeo de los tres resultados a los IDs nativos de mercado/selección.
- [x] Exclusión de eventos ambiguos, mercados incompletos, timestamps futuros y referencias obsoletas.
- [x] Inyección transitoria de referencias externas en Rust sin persistir cuotas del proveedor mientras no se verifiquen derechos de retención.
- [x] Coordinador conectado a PaperCycleCoordinator: Market Reference → Value/Edge → Execution Preflight → Circuit Breaker/Risk → reserva atómica → reconciliación.
- [ ] Verificar latencia/delay de cada bookmaker de referencia y habilitar referenceEligible solo con evidencia.
- [ ] Confirmar al menos dos fuentes independientes disponibles para cada evento/mercado en el plan gratuito real.
- [ ] Validar acceso Bwin autorizado y recibir cuotas ejecutables reales.
- [ ] Integrar generador de predicciones aprobado; sin este componente no se invoca automáticamente el coordinador.
- [ ] Pruebas Android instrumentadas del matching/mapeo contra fixtures representativos y end-to-end con proveedores simulados.
- [ ] Validación OOS, CLV y rentabilidad neta con datos prospectivos; sin ello no se habilitan recomendaciones de dinero real.
