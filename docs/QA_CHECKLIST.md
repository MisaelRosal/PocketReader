# PocketReader — Checklist de pruebas QA

Plan de pruebas manual para encontrar bugs y errores de la app.
Cada caso indica **pasos → resultado esperado**. Marca con `[x]` cuando pase.

**Entorno de pruebas:** Xiaomi Redmi Note 14 Pro+ 5G (2409BRN2CL), Android 16 / HyperOS.
**Herramientas útiles:**

```bash
# Ver errores en vivo durante toda la sesión
adb logcat -c
adb logcat | findstr /I "AndroidRuntime FATAL POCKET_READER"

# Arranje en frío (debe ser rápido, ~< 3 s)
adb shell am start -W com.rosales.pocketreader/.ui.main.MainActivity

# Estrés aleatorio de UI (correr mientras se prueba el resto)
adb shell monkey -p com.rosales.pocketreader --pct-syskeys 0 --pct-appswitch 5 -v 5000

# Fugas de espacio: caché/portadas no debe crecer sin control
adb shell run-as com.rosales.pocketreader du -sh cache files
```

---

## 1. Regresión de bugs ya corregidos (prioridad alta)

- [ ] **1.1 Crash al cambiar rápido de vistas.** Con y sin internet, cambiar
      Inicio → Biblioteca → Estadísticas → Ajustes 30 veces seguidas y rápido,
      mientras el shimmer de noticias carga → **ningún crash**. Repetir con el
      feed caído (modo avión) para forzar el `catch`.
      *Esperado:* sin `NullPointerException` en `HomeFragment`.
- [ ] **1.2 Duplicados por reimportación.** FAB → elegir un .cbz ya importado →
      aparece *"ya está en tu biblioteca"*, se abre el existente y **no** se crea
      una segunda fila.
- [ ] **1.3 Duplicados carpeta vs FAB.** Importar por FAB y luego sincronizar la
      carpeta que lo contiene → una sola fila. Re-sincronizar 3 veces → sigue en 1.
- [ ] **1.4 Portadas desde el inicio.** Sincronizar carpeta grande → overlay
      *"Escaneando…"* y progreso *"Preparando portadas… X de Y"*; al terminar,
      **todos** los cómics nuevos muestran portada y "Págs 1/N".
- [ ] **1.5 Overlay no parpadea.** Sincronizar carpeta con 1-2 cómics → el overlay
      **no** debe aparecer (diferido de 400 ms).
- [ ] **1.6 Estadísticas toman tiempo y páginas.** Con cronómetro: leer 3 min
      reales → el contador de tiempo sube ~3 min; visitar 12 páginas distintas →
      páginas +12.
- [ ] **1.7 "En curso" solo de cómics abiertos.** Sincronizar carpeta con 20
      cómics **sin abrirlos** → en Estadísticas, "En curso" = 0.
- [ ] **1.8 Sesiones cortas.** Leer 40 s, salir, volver y leer 40 s → tiempo
      total = 1 min (no se pierde por redondeo).
- [ ] **1.9 Modo oscuro.** Sistema en oscuro → el switch de Ajustes nace
      **encendido**; reiniciar la app y rotar el tema del sistema → persiste.
- [ ] **1.10 Título y orden del Inicio.** Texto *"Novedades de la biblioteca"*
      y el **primer** cómic de la fila = el último agregado (importar uno nuevo y
      debe aparecer primero).

## 2. Ciclo de vida y concurrencia

- [ ] **Rotación** en cada pantalla: Inicio, Biblioteca, Estadísticas, Ajustes,
      Lector, con BottomSheet abierto, durante la sync de carpetas y durante la
      importación de un cómic grande.
- [ ] **Botón Home** en mitad de una sync/importación → volver: el overlay
      **nunca** puede quedar visible (revisar `finally`/`onDestroy`).
- [ ] **Matar la app** desde Recientes y reabrir; abrir desde "Recientes" con
      "recordar último archivo" activado y desactivado.
- [ ] Cambiar de app con el lector abierto, esperar 1-2 min y volver → progreso
      conservado, sin reiniciar en la página 0.
- [ ] Cerrar el lector con el **BottomSheet de ajustes abierto**.
- [ ] Batería baja / modo ahorro (HyperOS mata el segundo plano con agresividad).

## 3. Archivos y KPIs (robustez)

- [ ] **.cbz de ~50 MB** → importa en < 3 s (si pasa de 3 s aparece el aviso
      *"El archivo es grande…"*).
- [ ] .cbr (RAR), .cbz con subcarpetas dentro, .cbz con **acentos/espacios/
      caracteres raros** y nombres muy largos.
- [ ] Archivo **vacío (0 bytes)**, .cbz corrupto (truncada), .png **renombrado**
      a .cbz, .zip sin imágenes → error con toast, **sin crash y sin fila
      huérfana** en la biblioteca.
- [ ] Importar y **rotar/matar la app a mitad** de la extracción → sin overlay
      colgado, sin filas "Págs 0" sin aviso.
- [ ] Archivo **borrado/movido** después de importado → abrirlo da error claro,
      sin crash.

## 4. SAF, carpetas y permisos

- [ ] Sincronizar carpeta **vacía**, carpeta con **subcarpetas anidadas** y
      carpeta con **> 1000 archivos** (límite del escáner).
- [ ] Revocar el permiso de la carpeta desde Ajustes del sistema → re-sincronizar:
      error controlado, **sin crash**.
- [ ] **Quitar carpeta sincronizada** → sus cómics desaparecen y **no quedan
      huérfanos**: verificar con
      `adb shell run-as com.rosales.pocketreader ls files/covers` y `ls cache`
      que no sobreviven portadas ni `reader_temp_*`.
- [ ] Sincronizar carpeta con 50+ cómics y revisar **espacio en disco**: la copia
      temporal debe descartarse (no acumular GBs en `cache/`).
- [ ] *Configuración → Permisos* de la app: `INTERNET` más los permisos de
      almacenamiento/medios (estos solo se piden la primera vez al importar).
- [ ] **Permiso denegado.** Importar un cómic → negar en el diálogo del sistema →
      aparece el aviso *"Permiso denegado…"* y el selector **no** se abre. Tocar
      el FAB de nuevo → **se repite el mismo diálogo** de solicitud. Probar lo
      mismo con "Agregar carpeta".
- [ ] **Permiso concedido después de negar** (en el diálogo repetido) → el
      selector se abre.
- [ ] **Negación permanente.** Tras 2 negaciones (o "No preguntar de nuevo"),
      el sistema ya no muestra su diálogo: tocar FAB/"Agregar carpeta" →
      diálogo *"Permiso requerido"* con **Abrir ajustes** → conceder ahí →
      volver y reintentar → el selector se abre.
- [ ] Concedido desde Ajustes del sistema → el FAB/"Agregar carpeta" abre el
      selector directamente sin volver a preguntar.

## 5. Estadísticas y coherencia de datos

- [ ] Suma total (páginas/tiempo) vs. suma manual de los días del calendario.
- [ ] **Cambiar la fecha/hora del sistema** (±1 día) → racha y calendario no
      deben romper el formato ni crashear.
- [ ] Cómics con extracción fallida (`totalPages = 0`) → **no** cuentan como
      "terminados".
- [ ] Home vs Estadísticas: los mini-contadores del Inicio deben coincidir con la
      vista completa.

## 6. Ajustes y apariencia

- [ ] Los 3 submenús (BottomSheets): abrir/cerrar rápido, rotar con el sheet
      abierto, tocar fuera para cerrar.
- [ ] **Filtro de luz azul**: mover el slider, salir y volver → persiste; se nota
      en el lector y **no** afecta a otras apps.
- [ ] **Teclas de volumen** apagadas → la página **NO** cambia.
- [ ] **Dirección de lectura** → el orden de páginas se invierte (verificar
      también con texto RTL).
- [ ] **Mantener pantalla encendida** → la pantalla no se apaga mientras se lee.
- [ ] **Recordar último archivo** → reiniciar la app y debe abrir el último;
      desactivarlo y no debe abrir nada.

## 7. Lector

- [ ] Página 1, última página, barra de progreso al 0 % y 100 %, swipe muy rápido
      durante 30 s.
- [ ] **Marcadores**: crear, ir a, eliminar, con nombres largos.
- [ ] Interrumpir a mitad de cómic (back, Home, kill) → reanuda en la página
      correcta.
- [ ] Barra del sistema/notch: la UI no se solapa (título "N / M" y seekbar
      visibles) y el toque para mostrar/ocultar la UI funciona.
- [ ] Página con imagen dañada dentro de un cómic válido → se salta / muestra
      placeholder, sin cerrar la app.

## 8. UI, visual y accesibilidad

- [ ] Título de cómic de **100+ caracteres** → sin truncamiento raro (grid, lista,
      "Continuar leyendo").
- [ ] **TalkBack** activado: recorrer Inicio, Biblioteca y Ajustes → todos los
      iconos-botón tienen descripción.
- [ ] Tamaño de fuente del sistema al **máximo** → ningún texto cortado.
- [ ] Bajar hasta el final de la Biblioteca con el **FAB**: no tapa el último
      elemento.
- [ ] Modo oscuro y claro: contraste de los textos del overlay de carga y de las
      tarjetas.
- [ ] Primera ejecución con biblioteca **vacía**: sin divisiones por cero ni
      vistas rotas.

## 9. Red

- [ ] Sin conexión → el shimmer se detiene y aparece *"error de noticias"*
      (**no** debe quedarse girando).
- [ ] Conexión lenta → timeout de 5 s → mensaje de error.
- [ ] Recuperar la red y cambiar de pestaña y volver → las noticias cargan sin
      observadores duplicados.

## 10. Estrés y automatización

- [ ] `monkey` con 5000 eventos → sin `FATAL EXCEPTION`.
- [ ] Sesión larga de pruebas → revisar `du -sh cache files` (sin crecimiento
      descontrolado).
- [ ] Revisar el logcat completo de la sesión (`AndroidRuntime`, `FATAL`,
      `POCKET_READER`) al terminar.

---

**Orden sugerido:** sección 1 (regresión, ~10 min) → 2 y 3 (crashes y presión
real) → dejar el `monkey` de la sección 10 corriendo de fondo mientras se prueba
el resto.
