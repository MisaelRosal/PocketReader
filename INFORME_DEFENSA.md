# INFORME DE DEFENSA TÉCNICA — PocketReader

**Proyecto:** PocketReader (lector de cómics CBR/CBZ para Android)
**Paleta/identidad:** "Tinta Cómic" — amarillo `#F2CB05`, tipografía única Poppins
**Fecha:** noviembre de 2026

> **Cómo usar este informe.** Está pensado para responder preguntas **individuales** del docente evaluador. La **Parte 1** contiene la defensa técnica organizada por temas y un banco de preguntas con respuestas (incluidas preguntas trampa). La **Parte 2** es el glosario de vocabulario técnico especializado. La **Parte 3** da la estrategia de respuesta: cómo encuadrar las decisiones, cómo contestar la pregunta sobre pruebas y qué **no** afirmar. Todas las citas remiten a archivos y símbolos **reales** del código fuente; puedes verificarlas en el proyecto.

---

# PARTE 1 — DEFENSA TÉCNICA

## 1. Ficha técnica

| Aspecto | Valor |
|---|---|
| Lenguaje | Kotlin (100 % del código de la app) |
| Archivos Kotlin / layouts | 25 archivos `.kt` / 24 layouts XML (`app/src/main`) |
| SDK | `minSdk 24` (Android 7.0) · `targetSdk 37` · `compileSdk 37` |
| Paquete | `com.rosales.pocketreader` (versión 1.0, `versionCode 1`) |
| Build | Gradle Kotlin DSL (`app/build.gradle.kts`), **KSP** para Room, **ViewBinding** activo, Java 11 + **desugaring** (`desugar_jdk_libs:2.0.4`) para usar `java.time` en API 24 |
| Persistencia | **Room 2.8.5** sobre **SQLite** (base `pocketreader_database`, versión **5**, 2 tablas) |
| Preferencias | `SharedPreferences` (`PocketReaderPrefs`) + **DataStore de preferencias** (`reader_settings`) |
| Concurrencia | **Corrutinas** `kotlinx-coroutines 1.7.3` (`Flow`, `suspend`, `Dispatchers`, `async/await`) |
| Red | `HttpURLConnection` + `XmlPullParser` (feed RSS), caché offline en SharedPreferences |
| Imágenes | **Coil 2.6.0** (portadas) |
| Formatos | **CBZ** con `java.util.zip.ZipFile` (JDK) · **CBR** con `unrar-android 1.0.1` (librería nativa NDK, soporta RAR5) |
| UI | Material 3, `ViewPager2` + `RecyclerView.Adapter` propio, PhotoView (zoom), CalendarView (estadísticas), Shimmer (carga de noticias), SplashScreen API |
| Arquitectura de pantalla | Activities/Fragments + **ViewBinding**; flujo reactivo Room `Flow` → `lifecycleScope` → `ListAdapter` |

### Dependencias: cuáles se usan y cuáles no (sé honesto antes de que pregunten)

**En uso:** Room (+`room-ktx`, compiler vía KSP), corrutinas, Coil, `preference-ktx`… **no**, ver apartado 3 de la Parte 3; en uso real: `unrar-android`, `swiperefreshlayout`, `kizitonwose/calendar`, `PhotoView`, `datastore-preferences`, `shimmer`, `core-splashscreen`, Material, ConstraintLayout, AppCompat, core-ktx, activity-ktx.

**Declaradas pero SIN uso en el código** (verificado: 0 referencias):

| Dependencia | Estado | Respuesta si preguntan |
|---|---|---|
| `androidx.lifecycle:lifecycle-viewmodel-ktx:2.7.0` | sin uso | "Declarada con intención de migrar; aún no hay `ViewModel`" (ver Parte 1 §2) |
| `androidx.lifecycle:lifecycle-livedata-ktx:2.7.0` | sin uso | Idem; el flujo reactivo se hace con `Flow` de Room |
| `com.github.PhilJay:MPAndroidChart:v3.1.0` | sin uso (0 referencias a `Chart`) | "Las estadísticas usan CalendarView + tarjetas; la gráfica quedó pendiente" |
| `net.lingala.zip4j:zip4j:2.11.5` | sin uso | "El CBZ se lee con `java.util.zip.ZipFile` de la JDK, sin dependencia extra" |
| `androidx.preference:preference-ktx:1.2.1` | sin uso | "Ajustes se implementó con layouts propios + bottom sheets, no con `PreferenceFragment`" |

**Consejo:** si quieres deshacerte de las cinco, es una limpieza de una línea cada una en `dependencies {}`. Pero **no las borres sin querer defender eso**: tenerlas declaradas y no usarlas es un punto que conviene explicar con la respuesta de la tabla.

---

## 2. Arquitectura y patrones de diseño

### 2.1 Estructura por capas (real, en el código)

```
app/src/main/java/com/rosales/pocketreader/
├── data/
│   ├── local/      → Room: AppDatabase, ComicBook, DailyStat, ComicDao, StatsDao, ReaderPreferences
│   └── network/    → RssParser, NewsItem
├── ui/
│   ├── main/       → MainActivity, ComicLibraryAdapter (Speed DIAL, pickers, navegación)
│   ├── library/    → LibraryFragment (filtros, colecciones, búsqueda)
│   ├── home/       → HomeFragment (recientes, noticias RSS, estadísticas mini)
│   ├── reader/     → ReaderActivity, ComicPagerAdapter (lector a pantalla completa)
│   ├── statistics/ → StatisticsFragment (calendario + totales)
│   └── settings/   → SettingsFragment (tema, lector, biblioteca)
└── utils/          → FolderSync, ComicFolderScanner, ComicExtractor, ComicArchiveReader,
                      ComicArchiveHelper, StoragePermission, ThemeHelper
```

**Defensa:** hay separación por responsabilidades — *datos* (`data/`), *presentación* (`ui/`) y *reglas de negocio/infraestructura* (`utils/`). La UI **nunca** toca archivos ni SQL directamente: pide a DAOs (`ComicDao`, `StatsDao`) y a utilidades (`FolderSync`, `ComicExtractor`).

### 2.2 Sobre MVVM: respuesta honesta y bien argumentada

**Hecho verificado:** el código **no usa `ViewModel` ni `LiveData`** (búsqueda sin coincidencias), aunque las dependencias están declaradas.

**Cómo defenderlo sin sonar improvisado** — tres argumentos:

1. **El patrón Observer SÍ está aplicado, con `Flow`.** La fuente de verdad es reactiva: `ComicDao.getAllComics(): Flow<List<ComicBook>>` (Room emite ante cada cambio de la tabla) y la UI se suscribe con `viewLifecycleOwner.lifecycleScope.launch { … collect { … } }` (p. ej. `LibraryFragment.kt:235`, `HomeFragment.kt:120`). Cuando cambias el progreso de lectura en `ReaderActivity`, la biblioteca **se actualiza sola** sin recargar nada. Ese es el corazón de MVVM: *vista observa un estado del modelo*.
2. **Lo que falta es la capa `ViewModel`, no el patrón.** La lógica vive en Activities/Fragments (`MainActivity`, `LibraryFragment`). Funciona porque el estado de pantalla es pequeño y Room concentra el estado real, pero **no es el ideal**: en una rotación de pantalla el Fragment se destruye y reconstruye, y el trabajo en curso debe reanudarse desde la BD (que es exactamente lo que ya hace el flujo reactivo).
3. **Es una decisión de alcance, no desconocimiento.** La app priorizó el dominio (SAF, CBR/CBZ, sincronización de carpetas, filtros). La migración a `ViewModel + StateFlow` está definida en la hoja de ruta (§12) y no toca la lógica existente porque **ya está separada en capas**.

> **Frase clave para la defensa:** *"La app no implementa la capa ViewModel de MVVM, pero sí su patrón subyacente —Observer reactivo sobre Flow— y su separación por capas; la ausencia de ViewModel es una deuda de diseño acotada y con migración planificada, no una arquitectura ad-hoc."*

### 2.3 Patrones de diseño presentes (con su nombre técnico)

| Patrón | Dónde está | Símbolo |
|---|---|---|
| **Singleton** | instancia única de la BD | `AppDatabase.getDatabase()` con `@Volatile` + `synchronized` (`AppDatabase.kt:17-47`) |
| **DAO (Data Access Object)** | acceso a SQLite | `ComicDao`, `StatsDao` (`@Dao`, `@Insert`, `@Query`, `@Update`) |
| **Repository *(parcial/implícito)** | agrupación de fuentes | `FolderSync` unifica árbol SAF + BD; `RssParser` encapsula red + caché |
| **Observer / flujo unidireccional** | UI reactiva | Room `Flow` → `lifecycleScope` → `ListAdapter.submitList` |
| **Adapter + ViewHolder** | listas | `ComicLibraryAdapter` (hereda `ListAdapter` con `DiffUtil`), `ComicPagerAdapter` |
| **Singleton object (Kotlin)** | utilidades sin estado | `object ComicFolderScanner`, `object ComicExtractor`, `object RssParser`, `object StoragePermission`, `object ThemeHelper` |
| **Estrategia *(ligera)** | lectura de archivos | `ComicArchiveReader(tempFile, isCbz)` bifurca ZIP/RAR tras una interfaz común |
| **Caché / offline-first** | noticias | `RssParser` escribe en SharedPreferences `news_cache` y sirve eso si falla la red |
| **Callback/lambda como contrato de UI** | interacción | `ComicLibraryAdapter(onComicClick, onComicLongClick, onComicOptionsClick)` |
| **Programación reactiva asíncrona** | todo el I/O | `suspend fun`, `Flow`, `withContext(Dispatchers.IO)` |

**Qué NO hay (y por qué está bien decirlo):** inyección de dependencias (Hilt/DI manual), `WorkManager`, navegación con Jetpack Navigation (se usa `FragmentTransaction.replace` + `BottomNavigationView`, `MainActivity.kt:398-402`), ni Jetpack Compose.

---

## 3. Ciclo de vida de componentes (Android Lifecycle)

### 3.1 Lo que se hace en cada etapa

| Etapa | Qué hace PocketReader | Evidencia |
|---|---|---|
| `onCreate` | `installSplashScreen()` **antes** de `super.onCreate`/`setContentView` (regla de la SplashScreen API), tema oscuro guardado, binding, navegación, procesamiento de intent de apertura | `MainActivity.kt:95-100` |
| `onSaveInstanceState` | persiste flags de pickers pendientes para sobrevivir a la muerte del proceso en background | `MainActivity.kt:377-381` |
| `onNewIntent` | la activity está en `singleTask`; al abrir un cómic desde el gestor con la app ya viva, recibe el intent aquí | `MainActivity.kt:526-530` |
| `onResume`/`onPause` del lector | reanuda/pausa la guardado del progreso; `onPause` escribe la página actual a la BD | `ReaderActivity.kt:465-478` (`saveProgressToDatabase()`) |
| `onDestroy` | `_binding = null` en Fragment (**patrón oficial para evitar fugas de memoria**), cancelación automática de corrutinas | `LibraryFragment.kt:1116-1119` |
| `onKeyDown` | teclas de volumen → pasar página (solo si la preferencia lo permite) | `ReaderActivity.kt:321` |

### 3.2 Ciclo de vida + corrutinas: por qué no hay fugas ni crashes

- **En Fragments se usa SIEMPRE `viewLifecycleOwner.lifecycleScope`** (no `lifecycleScope` del fragment): la corrutina muere cuando muere la **vista** (`onDestroyView`), que es cuando `_binding` se anula. Si se usara el scope del fragment, un `collect` podría escribir sobre un binding ya nulo → `NullPointerException`. Evidencia: `LibraryFragment.kt:235`, `HomeFragment.kt:94,120`, `StatisticsFragment.kt:93`, `SettingsFragment.kt:134`.
- **En `ReaderActivity` (Activity) se usa `lifecycleScope`**, cancelado en `onDestroy`: correcto porque su scope coincide con la vida de la ventana (p. ej. la recolección de preferencias `keepScreenOn.collect { … }`, `ReaderActivity.kt:261-266`).
- **Trabajo en background + vuelta al hilo principal:** `withContext(Dispatchers.IO)` para I/O y `withContext(Dispatchers.Main)` para tocar la UI (`MainActivity.kt:576-586`, `LibraryFragment.kt:652-660`, `ReaderActivity.kt:355-361`). Tocar vistas desde un hilo de fondo causa `CalledFromWrongThreadException`; el código lo evita explícitamente.
- **`runOnUiThread` para llamadas desde cualquier hilo:** `MainActivity.showLoading()/hideLoading()` (`MainActivity.kt:409-423`), pensado para llamarse desde corrutinas de sincronización.

> **Pregunta trampa previsible:** *"¿Por qué no usas `repeatOnLifecycle(STARTED)` en los `collect`?"* → Respuesta: los `collect` actuales viven en `lifecycleScope`, que se cancela en `onDestroy`; es correcto y sin fugas para Activities. En Fragments, el scope `viewLifecycleOwner` ya ata el collect a la vista. `repeatOnLifecycle` sería **mejora** (evita recolectar con la UI en background), y está en la hoja de ruta junto con `StateFlow`.

---

## 4. Persistencia: SQLite con Room

### 4.1 Esquema (versión 5, dos tablas)

```kotlin
@Database(entities = [ComicBook::class, DailyStat::class], version = 5, exportSchema = false)
```
(`AppDatabase.kt:10`)

- **`comics_table`** — `ComicBook.kt`: `id` (PK autoincremental), `title`, `filePath` (URI del archivo), `coverFilePath`, `currentPage`, `totalPages`, `addedDate`, `lastRead`, `collectionName` (default `"General"`), `fileSize` (default 0).
- **`daily_stats_table`** — `DailyStat.kt`: `date` (PK, texto `"YYYY-MM-DD"`), `pagesRead`, `readingTimeMinutes`.

### 4.2 DAO: CRUD reactivo

- `ComicDao.insertComic()` con `@Insert(onConflict = OnConflictStrategy.REPLACE)` → `suspend` (puede llamarse desde corrutina, Room lo ejecuta en su executor).
- `ComicDao.getAllComics(): Flow<List<ComicBook>>` ordenado por `addedDate DESC` → **la UI se entera de cualquier cambio**.
- `updateCurrentPage()` — update directo y mínimo "ultra rápido para usar al salir del lector" (comentario en `ComicDao.kt:28-29`): actualiza **solo** la columna de página en vez de reescribir la fila entera.
- `StatsDao`: `getTotalPagesRead(): Flow<Int?>` y `getTotalReadingTime(): Flow<Int?>` — agregados (`SUM`) calculados **en la propia base**, no en Kotlin (menos datos a traer a memoria).

### 4.3 Migraciones: cómo se evita perder la biblioteca

```kotlin
private val MIGRATION_4_5 = object : Migration(4, 5) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE comics_table ADD COLUMN fileSize INTEGER NOT NULL DEFAULT 0")
    }
}
```
(`AppDatabase.kt:22-26`) — añade una columna **sin borrar datos**; registrado con `.addMigrations(MIGRATION_4_5)`.

> **Pregunta trampa:** *"¿Por qué `fallbackToDestructiveMigration(true)`? ¿No borra los datos del usuario?"* → **Respuesta correcta:** el `fallback` **solo** se activa si **no existe** un camino de migración entre las versiones implicadas (p. ej. saltar de v1 a v5 sin migraciones intermedias). La migración v4→v5 **está declarada y se ejecuta**, conservando la biblioteca. El fallback es la red de seguridad para casos sin migración escrita, y está comentado en el código como medida de desarrollo (`AppDatabase.kt:40-41`). *Admisión honesta:* en producción se recomienda **quitarlo** y escribir todas las rutas, porque un fallback destructivo borraría la biblioteca del usuario. Ver §12.
> **Segunda trampa:** *"¿`exportSchema = false`? ¿Cómo testas las migraciones?"* → Honestamente, con `exportSchema = false` no se exportan los JSON de esquema para `MigrationTestHelper`; es una mejora de la hoja de ruta. Decirlo tal cual.

### 4.4 Dos sistemas de preferencias (y por qué)

- **`SharedPreferences` "PocketReaderPrefs"**: filtros de biblioteca, carpetas sincronizadas, caché de noticias (`news_cache`), permiso preguntado. Elegido por simplicidad y porque muchos consumidores lo leen de forma síncrona (`prefs.getInt(...)` al restaurar filtros, `LibraryFragment.restoreSavedFilters()`).
- **DataStore `reader_settings`** (`ReaderPreferences.kt:15`): preferencias del lector (pantalla encendida, teclas de volumen, dirección, filtro azul…). Elegido porque se **leen como `Flow`** y se coleccionan en tiempo real en el lector: `readerPrefs.keepScreenOn.collect { … }` cambia el flag de ventana **al instante** sin reiniciar la pantalla (`ReaderActivity.kt:261-266`).

> **Defensa:** *"Dos mecanismos por razones semánticas: SharedPreferences para estado de UI que se lee una vez, DataStore para preferencias observables que deben reaccionar en caliente. Unificarlos es posible pero sin beneficio funcional inmediato; lo agrupa la hoja de ruta."*

---

## 5. Concurrencia: corrutinas, Dispatchers y flujo de datos

### 5.1 Mapa de hilos

| Operación | Hilo | Código |
|---|---|---|
| Abrir/leer el archivo del cómic, extraer portada, contar páginas | `Dispatchers.IO` | `ComicExtractor.kt:43,66` (`withContext(Dispatchers.IO)`) |
| Escanear carpeta sincronizada + inserciones | `Dispatchers.IO` | `FolderSync.kt:46` |
| Descargar y parsear el RSS | `Dispatchers.IO` | `RssParser.kt:20` |
| Consultas de estadísticas en paralelo | `async` + `await` | `StatisticsFragment.kt:99-104` |
| Consultas de biblioteca desde Fragments | `viewLifecycleOwner.lifecycleScope` (Room usa su propio executor) | `LibraryFragment.kt:235` |
| Operaciones mixtas I/O + UI | `launch(Dispatchers.IO)` → `withContext(Dispatchers.Main)` | `MainActivity.kt:576-586` |

### 5.2 Decisiones destacadas

- **`async/await` para paralelizar:** `StatisticsFragment` lanza **cuatro** consultas independientes (`getAllStats`, `getAllComics`, `getTotalPagesRead`, `getTotalReadingTime`) con `async` y las espera con `await` → se ejecutan **en paralelo** y la pantalla se bloquea el tiempo de la más lenta, no de la suma (`StatisticsFragment.kt:95-133`).
- **Room ya trae su propio dispatcher:** los `Flow` y `suspend` de Room se ejecutan en el executor de la librería; por eso los `collect` pueden vivir en el scope principal sin congelar la UI.
- **Cancelación cooperativa:** todo el trabajo vive en scopes ligados al ciclo de vida; al destruirse la pantalla, las corrutinas se cancelan (comprobado en `onDestroyView` → `_binding = null` sin fugas).
- **`collectLatest`** para el filtro azul (`ReaderActivity.kt:309`): si cambia rápido, se descarta el valor anterior obsoleto.
- **Sin `GlobalScope`:** todo está atado a un scope dueño del ciclo de vida (regla clave para la defensa).

> **Pregunta trampa:** *"¿Qué pasa si giro la pantalla a mitad de una importación?"* → La importación corre en `lifecycleScope` de la Activity: si la Activity se destruye, la corrutina se cancela; la fila no se inserta a medias porque la inserción es una transacción atómica de Room (`insertComic` es una única llamada). La reanudación correcta del trabajo largo pasa a `WorkManager` (hoja de ruta §12).

---

## 6. Archivos, SAF y permisos

### 6.1 Storage Access Framework: el mecanismo REAL de acceso

- **Selección de archivo:** `ACTION_OPEN_DOCUMENT` vía `registerForActivityResult` → `filePickerLauncher` (`MainActivity.kt:49-53`).
- **Selección de carpeta:** `ACTION_OPEN_DOCUMENT_TREE` → `folderPickerLauncher` (`MainActivity.kt:59`), permiso **persistente** para ese árbol (lo otorga el sistema, no hay que pedirlo cada vez).
- **Apertura desde el gestor de archivos:** 3 `intent-filter` `ACTION_VIEW` en el manifest (apertura de `.cbz`/`.cbr` desde cualquier app) → `MainActivity.openComicFromIntent()` (`MainActivity.kt:516-524`) con consumo de la URI (`intent.data`) y `onNewIntent` para cuando la app ya estaba viva.
- **Lectura:** todo pasa por `contentResolver` sobre la URI; **la app no necesita rutas absolutas** y funciona con proveedores de nube.

### 6.2 Permisos: solo de cortesía (y el flujo de `USER_FIXED`)

Manifest (`AndroidManifest.xml:6-9`):
```xml
<uses-permission android:name="android.permission.READ_EXTERNAL_STORAGE" android:maxSdkVersion="32" />
<uses-permission android:name="android.permission.READ_MEDIA_IMAGES" />
<uses-permission android:name="android.permission.READ_MEDIA_VISUAL_USER_SELECTED" />
<uses-permission android:name="android.permission.INTERNET" />
```

**Defensa clave:** el acceso real a los archivos lo da **SAF**, no estos permisos. `READ_MEDIA_IMAGES` se solicita solo como **cortesía** para mostrar una previsualización/diálogo antes de lanzar el picker; si se deniega, el flujo continúa igual.

**Flujo de `USER_FIXED` (pregunta probable):** `StoragePermission.kt:10-20` — mientras el sistema permita preguntar, cada intento re-muestra el diálogo del sistema; cuando la negación queda **fija** (`FLAG_USER_FIXED`: el sistema ya no pregunta y deniega solo), la app muestra **un diálogo propio con botón "Abrir ajustes"**, único camino para concederlo. Es el manejo correcto del caso en que `shouldShowRequestPermissionRationale` devuelve `false` tras una negación permanente.

**`maxSdkVersion="32"`** en `READ_EXTERNALStorage`: desde Android 13 (API 33) ese permiso no existe; se aplica el modelo de **medios seleccionados** (`READ_MEDIA_VISUAL_USER_SELECTED`) — el usuario concede acceso parcial a fotos/videos elegidos, patrón "Selected Photos Access".

### 6.3 Sincronización de carpetas (`FolderSync`) — dos fases

1. **Fase 1 — escaneo y deduplicación:** `ComicFolderScanner` recorre el árbol con tope de seguridad `MAX_DOCUMENTS_VISITED = 1000` (`ComicFolderScanner.kt:20`), consultando **solo metadatos** (nada de leer contenido: escaneo ligero). Cada archivo se indexa por `documentKey(uri)` = `autoridad/idDocumento`. Un cómic ya presente con la misma clave **no se reinserta**. Detecta además **renombrados externos** (misma extensión + mismo tamaño → actualiza `filePath` y `title`).
2. **Fase 1b — inserción de nuevos** con detección de **gemelos cross-provider** por nombre + tamaño (`isSameComicFile`): si el mismo archivo entró antes por el gestor de archivos (otra autoridad → otra clave), **no se duplica**; se *adopta* la URI del árbol escaneado para que los siguientes escaneos lo reconozcan por clave.
3. **Fase 2 — limpieza de huérfanos:** un cómic cuya URI ya no existe en el árbol se elimina (o se empareja con el archivo nuevo, fase de renombrados).

**Por qué existía el bug de duplicados (pregunta posible):** la clave de documento **no es comparable entre proveedores** (SAF `com.android.externalstorage.documents/…` vs. la autoridad del gestor). La solución cruza **nombre + extensión + tamaño** cuando ambos lados lo informan (`fileNameOf`, `isSameComicFile`, `queryFileSize` con `OpenableColumns.SIZE`). *Defensa:* identidad de archivo = clave de proveedor **o** (nombre + tamaño), con salvaguardas para no fusionar archivos distintos con el mismo nombre.

### 6.4 Importación y apertura

`processSelectedFile(uri)` (`MainActivity.kt:532`) → valida extensión `.cbz/.cbr` → `saveComicToDatabase` → `extractCoverAndCountPages` (lee el archivo, genera portada, cuenta páginas) → inserta en Room. **Deduplicación previa:** `findExistingComic(uri)` busca por clave de documento y, en su defecto, por nombre+tamaño → si ya existe, toast *"Este cómic ya está en tu biblioteca. Abriendo…"* y abre la fila existente **sin reimportar**.

---

## 7. Dominio: formatos CBR/CBZ

### 7.1 Lectura de archivos

- **CBZ (ZIP):** `java.util.zip.ZipFile` — entrada de la JDK, sin dependencia externa (`ComicArchiveReader.kt:5,15`).
- **CBR (RAR):** `com.github.awxkee.unrar.RarFile` — librería **nativa NDK** con soporte **RAR5**, necesaria porque RAR es formato propietario sin implementación en la JDK (`ComicArchiveReader.kt:3,23`).
- Ambos se normalizan a una **lista ordenada de rutas de imagen** filtrando por `ComicArchiveHelper.isImageFile()` y descartando directorios (`ComicArchiveReader.kt:16-30`): el lector no distingue después el formato de origen.

### 7.2 Copia temporal: por qué se hace

El lector **no** lee directamente de la URI (que puede ser de un proveedor de nube, lenta o insegura). `ComicExtractor.copyUriToTempFile` copia a `cacheDir/reader_temp_<id>` (`ComicExtractor.kt:21-22`) y sobre ese archivo se abre el `ZipFile`/`RarFile` (`ReaderActivity.kt:369-377`). Ventajas: lectura aleatoria rápida, independencia del proveedor, y **la caché la limpia el sistema** si falta espacio.

> **Defensa:** *"Es un buffer local entre un proveedor de contenido (potencialmente remoto) y una API que exige un `File`. El costo es una copia; se mitigó midiendo el tiempo y avisando si la carga es lenta (toast de carga >1 s, `MainActivity.kt:637`)."*

### 7.3 Manifest: por qué TRES intent-filters para abrir CBR/CBZ

Regla de combinación de `<data>` en Android: **atributos dentro del mismo `intent-filter` se combinan en OR por atributo, pero la combinación MIME+pathPattern+scheme es restrictiva**. Los gestores reportan MIME inconsistentes, así que se cubren los tres escenarios (siguiendo la guía oficial "Android intent filter data test"):

1. **MIME del cómic** (`application/x-cbz`, `vnd.comicbook+zip`, `x-cbr`, `vnd.comicbook-rar`, …) — `AndroidManifest.xml:32-47`
2. **URI `content`/`file` + extensión** (`pathPattern=".*\.cbz"` …) **+ MIME genérico** (`application/zip`, `octet-stream`, …) — `AndroidManifest.xml:50-71`
3. **Solo URI + extensión**, sin exigir MIME (algunos gestores no informan) — `AndroidManifest.xml:74-88`

Verificado con `cmd package query-activities` en 5 escenarios: resuelve en todos y es el **único** app candidato para `application/vnd.comicbook-rar`.

**Manejo de la URI entrante:** `openComicFromIntent` limpia `intent.data` tras consumirla (para no reimportar al rotar/reanudar), valida extensión con `uriTail = substringBefore('?')` (las URIs de contenido llevan query de tokens), y `onNewIntent → setIntent + procesar` para la app ya viva.

---

## 8. UI/UX

### 8.1 Identidad visual ("Tinta Cómic")

- **Color primario `#F2CB05`** (amarillo tinta) definido en el tema.
- **Poppins como fuente única:** `res/font/poppins.xml` (regular/medium/semibold/bold) y **overrides en `styles.xml`** para los componentes Material (`Widget.Material3.*`) de modo que **toda** la app herede Poppins sin repetir `fontFamily` en cada layout (DRY aplicado a tipografía).
- **Biblioteca en cuadrícula** (grid), títulos alineados, splash con la API SplashScreen (`installSplashScreen`, `MainActivity.kt:95`).

### 8.2 Componentes y microinteracciones

| Componente | Técnica | Evidencia |
|---|---|---|
| Speed dial (FAB → importar/sincronizar) | animaciones escalonadas: velo 200 ms, rotación FAB 200 ms, sub-FABs 180 ms con retardo 70 ms | `MainActivity.kt:391-395` |
| Pull-to-refresh | `SwipeRefreshLayout` con `isRefreshing=false` en `finally` (siempre se apaga, incluso si falla) | `LibraryFragment.kt:1111` |
| Lector inmersivo | `WindowInsetsControllerCompat.hide(systemBars)` + `BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE` | `ReaderActivity.kt:544-547` |
| Zoom / pasar página | PhotoView (pellizco) para zoom; deslizar horizontal = página; **toque único = alternar barras** | `ReaderActivity.kt:141-142` (`getChildAt(0)?.setOnClickListener { toggleUiVisibility() }`) |
| Filtros de biblioteca | chips combinables por estado (unión) + modificadores A-Z/Tamaño/Fecha, persistidos en SharedPreferences | `LibraryFragment.kt:420-496` |
| Noticias | Shimmer (esqueleto de carga) mientras llega el RSS; caché offline `news_cache` | `fragment_home.xml:263-275`, `RssParser.kt:16-18` |
| Estadísticas | CalendarView con `dayBinder` personalizado + tarjetas de totales | `StatisticsFragment.kt:56` |
| Bottom sheets | opciones de cómic, colecciones, ajustes del lector | `bottom_sheet_*.xml` |
| Navegación | `BottomNavigationView` + `FragmentTransaction.replace` + FAB oculto en pantallas sin acción | `MainActivity.kt:143-164, 398-402` |

### 8.3 Accesibilidad y UX de errores

- Diálogo propio para permiso bloqueado con salida a Ajustes (§6.2).
- Toasts descriptivos en español para éxito/error (`MainActivity.kt:640,649`), incluyendo formato no soportado (`:568`).
- Estados de error visibles en noticias (`tvNewsError`) con el shimmer detenido siempre (`HomeFragment.kt:138-168`).
- `setOnApplyWindowInsetsListener` para respetar las barras del sistema (`MainActivity.kt:125`).

### 8.4 Bug de rendimiento resuelto: el chip "Ver Todo" (caso de estudio)

**Síntoma:** alternar "Ver Todo" causaba lag.
**Diagnóstico:** el arbitraje de selección corregía los chips **dentro del listener del grupo**, re-disparándolo en cascada → 2–3 `saveFilterSelection()` + `applyFilters()` por toque, el chip rebotando (marca→desmarca→marca) y re-midiendo el ChipGroup en el mismo frame; además el resultado **casi nunca cambiaba** ("Ver Todo" = lista completa = mismo `filteredList`).
**Solución:** chip **eliminado**; "sin chips de estado marcado" = mostrar todo (función ya implícita en `applyFilters`, `LibraryFragment.kt:420`); listener a una sola pasada; migración transparente de selecciones viejas vía `KNOWN_FILTER_IDS`; y **guard** `if (filteredList != adapter.currentList)` antes de `submitList` para no forzar diffs inútiles (`LibraryFragment.kt:496`).
**Lección defendible:** *diagnóstico de re-entrancia en listeners + eliminar redundancia en vez de optimizarla.*

---

## 9. Rendimiento y robustez

### 9.1 Rendimiento

- **`ListAdapter` + `DiffUtil`** (`ComicLibraryAdapter`): la cuadrícula solo recalcula lo que cambió (nada de `notifyDataSetChanged`).
- **Guard de `submitList`** con lista idéntica (§8.4).
- **Portadas con Coil**: cargado asíncrono, con caché y recycling de peticiones al hacer scroll.
- **Agregados en SQL** (`SUM` en `StatsDao`), no en memoria.
- **`async` paralelo** en estadísticas (§5.2).
- **Escaneo de carpetas solo de metadatos** + tope de 1000 documentos (`ComicFolderScanner.kt:12-20`).
- **`updateCurrentPage` mínimo** al salir del lector (`ComicDao.kt:28`).
- **Caché de noticias** en SharedPreferences: sin red si ya hay contenido.
- **Desugaring** para usar `java.time` sin elevar `minSdk` (compatibilidad + API moderna).
- Medición real: toast si la importación tarda >1 s (`MainActivity.kt:637`).

### 9.2 Robustez (manejo de errores)

| Riesgo | Mitigación | Evidencia |
|---|---|---|
| Archivo dañado / formato inválido | try/catch con mensaje *"Archivo dañado o formato inválido"*; la app **no** se cae | `MainActivity.kt:649` |
| Proveedor que no informa nombre/tamaño | fallbacks (`incomingFileName`, `queryFileSize` → 0) que **degradan** la deduplicación en vez de fallar | `MainActivity.kt` |
| Detección de duplicados que falla | catch → null → se permite importar: *"nunca debe impedir abrir un archivo"* | `findExistingComic` |
| Cancellation/vida de la vista | `viewLifecycleOwner.lifecycleScope` + `_binding = null` | `LibraryFragment.kt:1116` |
| URI con query (`?token=…`) | `substringBefore('?')` en la validación de extensión | `openComicFromIntent` |
| Árboles infinitos/enormes | `MAX_DOCUMENTS_VISITED = 1000` | `ComicFolderScanner.kt:20` |
| Red caída | timeouts de 5 s + caché offline + UI de error | `RssParser.kt:27-28` |
| Proceso matado en background | `onSaveInstanceState` con flags de pickers | `MainActivity.kt:377` |
| Filtros guardados con ids obsoletos | `KNOWN_FILTER_IDS` filtra al restaurar | `LibraryFragment.kt` |
| Doble creación de la BD (multi-hilo) | `@Volatile` + doble chequeo con `synchronized` | `AppDatabase.kt:17-47` |
| Clics duplicados en speed dial | estado `speedDialOpen` + scrim que traga el toque | `MainActivity.kt:194-195` |

### 9.3 Limitaciones reconocidas (decirlas te da credibilidad)

1. Sin `ViewModel`: el estado de pantalla no sobrevive a rotación por sí solo (se reconstruye desde la BD).
2. Sin `WorkManager`: importaciones largas mueren si la app se destruye.
3. Sin pruebas automatizadas (ver Parte 3 §3).
4. `fallbackToDestructiveMigration(true)` y `exportSchema = false` (§4.3).
5. Dependencias declaradas sin uso (§1).
6. Tres sistemas de navegación implícitos (transacciones manuales, sin NavHost).
7. Sin inyección de dependencias: la BD se obtiene por `AppDatabase.getDatabase(context)` en cada capa (acoplamiento al contexto).

---

## 10. Banco de preguntas del docente (Q&A)

### A. Arquitectura y patrones

**P1. ¿Qué arquitectura sigue la app? ¿Es MVVM?**
Es una arquitectura **por capas** (data / ui / utils) con **flujo reactivo unidireccional**: Room (`Flow`) como fuente de verdad → suscripción en la UI (`lifecycleScope`) → actualización vía `ListAdapter`. **No** implementa la capa `ViewModel` de MVVM; sí el patrón Observer que MVVM exige. Hay separación de responsabilidades y la persistencia está encapsulada en DAOs. La migración a `ViewModel + StateFlow` está planificada (§12).

**P2. ¿Cuál es el patrón Singleton y dónde lo usas?**
`AppDatabase.getDatabase()`: una sola instancia de la BD, garantizada con `@Volatile` (visibilidad entre hilos) + `synchronized` (exclusión mutua en la creación) — `AppDatabase.kt:17-47`. También `object` de Kotlin: `ComicExtractor`, `RssParser`, `StoragePermission`, etc.

**P3. ¿Qué es un DAO y por qué usarlo?**
Data Access Object: interfaz anotada con `@Dao` que Room implementa en tiempo de compilación (KSP) traduciendo anotaciones a SQL. Aísla el SQL de la UI, da **type safety**, y permite `Flow` (reactividad) sin escribir `Cursor` a mano. Ej.: `ComicDao`.

**P4. ¿Qué patrón Observer usas?**
`Flow` de Room. `getAllComics()` emite una nueva lista ante cada cambio de tabla; la UI se suscribe y refresca. Es el mismo principio que `LiveData`, implementado con la API moderna de corrutinas.

**P5. ¿Qué es un Repository y tienes uno?**
Capa que unifica fuentes de datos (BD, red, archivos) y expone una API única al resto. **No hay una clase `Repository` nominal**; sus responsabilidades están distribuidas: `FolderSync` (SAF + BD), `RssParser` (red + caché). Formalizar un `Repository` está en la hoja de ruta. *(No inventes: admite que es parcial.)*

**P6. ¿Por qué no usas Hilt/DI?**
El proyecto es de alcance acotado y el grafo de dependencias es simple (una BD, utilidades sin estado). `AppDatabase.getDatabase(context)` cumple el rol de proveedor. La DI se vuelve necesaria cuando haya múltiples implementaciones (p. ej. fakes para tests): parte del roadmap.

**P7. ¿Compose o XML? Por qué.
XML con **ViewBinding** (genera clases tipadas de los layouts, sin `findViewById` ni casts). Es el enfoque maduro y el que ya domina el equipo; Compose es una reescritura completa de la UI con curva y riesgo propios. Migración incremental posible (Compose convive con XML) pero fuera del alcance actual.

**P8. ¿Qué es DiffUtil y por qué no `notifyDataSetChanged()`?**
Calcula la **diferencia mínima** entre la lista vieja y la nueva (items añadidos/quitados/movidos) y anima/actualiza solo eso. `notifyDataSetChanged()` invalida **toda** la lista: pierde animaciones, rompe el scroll y es costoso. Por eso se usa `ListAdapter` (que integra DiffUtil).

### B. Ciclo de vida

**P9. ¿Qué pasa cuando giras la pantalla?**
Se destruyen Activity y vistas: los Fragments recrean el binding, y el estado se recupera de la **fuente de verdad reactiva** (Room `Flow` re-emite la lista) y de `onSaveInstanceState` (flags de pickers). Las corrutinas del scope de la vista se cancelan sin fugas. Es el punto exacto donde un `ViewModel` evitaría re-ejecutar trabajo — reconocido como mejora.

**P10. ¿Por qué `_binding = null` en `onDestroyView`?**
El binding referencia **vistas destruidas** al salir del fragment. Mantenerlo produce **fugas de memoria** (la vista vieja no se recolecta) y posibles `NullPointerException` si una corrutina tardía lo usa. Es el patrón documentado por Android para Fragments con ViewBinding.

**P11. ¿Cuál es la diferencia entre `lifecycleScope` y `viewLifecycleOwner.lifecycleScope`?**
El primero muere con el **Fragment**; el segundo con su **vista** (`onDestroyView`). En Fragments se usa el segundo: si un `collect` viviera hasta `onDestroy` del fragment, escribiría sobre un binding ya nulo. En Activities (`ReaderActivity`) `lifecycleScope` basta porque vista y ciclo coinciden.

**P12. ¿Qué es `onSaveInstanceState` y para qué lo usas?**
Guarda estado efímero ante **muerte del proceso** en background (no ante rotación simple). `MainActivity` guarda `pendingFilePicker`/`pendingFolderPicker` (`:377-381`) para no perder la intención de lanzar un picker si Android mata la app mientras el selector de archivos está abierto.

**P13. ¿Qué hace `installSplashScreen()` y por qué antes de `setContentView`?**
Es la SplashScreen API (compat): debe instalarse **antes** de crear la UI para controlar la ventana desde el primer frame; si se hace después, parpadea la pantalla de arranque del sistema. `MainActivity.kt:95`.

**P14. ¿Dónde guardas el progreso de lectura y por qué ahí?**
En `onPause` del lector (`ReaderActivity.kt:470-478` → `saveProgressToDatabase()`): es el momento garantizado antes de que la pantalla pierda foco (el usuario puede no volver a `onDestroy` nunca). Se actualiza solo la columna `currentPage` (update mínimo).

### C. Persistencia

**P15. ¿Por qué Room si hay SQLite directo?**
SQLite a mano obliga a `ContentValues`, `Cursor`, manejo de `null`, SQL en strings (errores en runtime) y código boilerplate por cada consulta. Room añade: **verificación en compilación** del SQL y de los mapeos (KSP), `Flow` reactivo, `suspend` sin bloquear hilos, y migraciones tipadas. Es el ORM oficial de Android sobre SQLite.

**P16. Explica tu esquema.**
Dos tablas: `comics_table` (biblioteca: título, URI, portada, progreso, fechas, colección, tamaño) y `daily_stats_table` (estadísticas diarias: fecha PK, páginas, minutos). Versión 5 de la BD.

**P17. ¿Qué es una migración y cuál implementas?**
Script para transformar el esquema de una versión a otra **conservando datos**. `MIGRATION_4_5` ejecuta `ALTER TABLE comics_table ADD COLUMN fileSize INTEGER NOT NULL DEFAULT 0` — añade el campo de tamaño sin tocar las filas existentes (`AppDatabase.kt:22-26`).

**P18. ¿Qué hace `fallbackToDestructiveMigration(true)`?** *(trampa)*
**Solo** cuando **no existe** migración entre las versiones implicadas, permite **recrear** la BD en vez de romper. Con `MIGRATION_4_5` registrado, el camino 4→5 conserva los datos; el fallback cubre saltos sin migración escrita (está comentado en el código como medida de desarrollo). En producción conviene retirarlo y escribir todas las rutas — es una de las mejoras de la hoja de ruta.

**P19. ¿Qué es `exportSchema = false` y su implicación?** *(trampa)*
Indica que Room **no** exporta el JSON del esquema por versión. Consecuencia: no se puede usar `MigrationTestHelper` para testear migraciones automáticamente. Es una deuda honesta reconocida; la mejora es exportar los esquemas a `app/schemas/`.

**P20. ¿Qué es `OnConflictStrategy.REPLACE`?**
Al insertar una fila con PK ya existente, se **sustituye** la fila en vez de fallar. Se usa en inserciones idempotentes (p. ej. reinsertar un día de estadística).

**P21. ¿Por qué `SUM` en SQL y no en Kotlin?**
`getTotalPagesRead(): Flow<Int?>` agrega en la base: solo viaja **un entero** a la app, en vez de traer todas las filas y sumarlas en memoria (menos I/O, menos RAM, y se actualiza solo al cambiar la tabla).

**P22. SharedPreferences vs DataStore: ¿por qué dos?** *(trampa)*
`SharedPreferences` para estado que se lee una vez de forma síncrona (filtros, carpetas, caché); **DataStore** para preferencias del lector que se **coleccionan como `Flow`** y deben reaccionar en caliente (`keepScreenOn.collect` cambia el flag de ventana al instante). Es una decisión semántica, no despiste. Unificarlos está en el roadmap sin urgencia funcional.

### D. Concurrencia

**P23. ¿Qué es una corrutina y qué aporta frente a un hilo?**
Unidad de ejecución **suspendible** gestionada por Kotlin: puede pausar (`suspend`) sin bloquear el hilo, se anida a un scope (cancelación automática), y es mucho más ligera que un `Thread` (miles frente a decenas). Permite escribir código asíncrono secuencial y legible.

**P24. ¿Qué es `Dispatchers.IO` y por qué `withContext`?**
`Dispatchers.IO` ejecuta en un pool optimizado para **entrada/salida** (archivos, red, BD). `withContext(Dispatchers.IO) { … }` cambia el hilo **solo** para ese bloque y devuelve el resultado al hilo original — evita bloquear el hilo principal (que dibuja los frames; bloquearlo >16 ms causa tirones, >5 s ⇒ **ANR**).

**P25. ¿Por qué `withContext(Dispatchers.Main)` al final?**
Las vistas **solo** se tocan en el hilo principal; hacerlo desde `IO` lanza `CalledFromWrongThreadException`. El patrón del proyecto es `launch(IO) { trabajo; withContext(Main) { actualizarUI() } }`.

**P26. ¿Qué es `async/await` y dónde lo usas?**
Lanza una corrutina **devolviendo un `Deferred`** (resultado futuro) sin bloquear. En `StatisticsFragment.kt:99-104` se lanzan 4 consultas en paralelo y se esperan con `await`: el tiempo total ≈ la más lenta, no la suma.

**P27. ¿Qué es un `Flow` y cómo se consume?**
Secuencia **asíncrona y emisiva** de valores (puede emitir muchos a lo largo del tiempo). Se consume con `collect { }` dentro de una corrutina. Room expone `Flow<List<T>>` que re-emite ante cada cambio. `collectLatest` descarta el valor anterior si llega otro antes de procesarlo (usado en el filtro azul del lector).

**P28. ¿Hay riesgo de fugas de corrutinas?**
No, porque **no** se usa `GlobalScope`: todo corre en `lifecycleScope`/`viewLifecycleOwner.lifecycleScope`, cancelados por el ciclo de vida al destruir pantalla/vista.

**P29. ¿Qué pasa si la app entra en background a mitad de una importación?**
La corrutina se cancela con el scope. Room inserta de forma **atómica** (una llamada = una transacción), así que no quedan filas a medias. Para trabajos que **deben** sobrevivir (descargas, sync), la solución es `WorkManager`: pendiente en el roadmap.

### E. Archivos, SAF y permisos

**P30. ¿Qué es SAF y por qué no `READ_EXTERNAL_STORAGE` directo?**
Storage Access Framework: API de sistema (pickers `ACTION_OPEN_DOCUMENT`/`_TREE`) que otorga **permisos URIs persistentes** sobre archivos elegidos por el usuario, sin necesidad de permisos de almacenamiento globales. Ventajas: funciona con nube y proveedores de terceros, el usuario controla qué se comparte, y Google Play lo exige para bienes compartidos (scoped storage).

**P31. ¿Entonces para qué pides permisos de medios?**
Solo de **cortesía**: `READ_MEDIA_IMAGES` para previsualizar antes de importar. El acceso real es SAF: si se deniega, todo el flujo sigue funcionando (`StoragePermission.kt:10-20`).

**P32. ¿Qué es `USER_FIXED` y cómo lo manejas?**
Flag del sistema: tras negar varias veces, **no vuelve a preguntar** y deniega solo (`shouldShowRequestPermissionRationale = false` en ese estado). La app lo detecta y muestra **un diálogo propio con botón hacia los Ajustes** — único camino para conceder, ya que el diálogo del sistema ya no aparecerá.

**P33. ¿Por qué `maxSdkVersion="32"` en `READ_EXTERNAL_STORAGE`?**
Desde API 33 ese permiso fue reemplazado por el modelo de medios; pedirlo sería inútil/incorrecto. Se usa `READ_MEDIA_IMAGES` + `READ_MEDIA_VISUAL_USER_SELECTED` (acceso a fotos seleccionadas, patrón Android 13+).

**P34. ¿Cómo funciona abrir un cómic desde el gestor de archivos?**
3 `intent-filter` `ACTION_VIEW` en el manifest (MIME, extensión, o ambos — §7.3) → `MainActivity.openComicFromIntent()` lee `intent.data`, valida la extensión, deduplica (`findExistingComic`) e importa. `onNewIntent` cubre el caso de app ya viva (launchMode `singleTask`).

**P35. ¿Por qué el mismo cómic se importaba dos veces (bug) y cómo lo arreglaste?** *(muestra tu proceso)*
La deduplicación comparaba la **clave de documento** `autoridad/id`; el SAF y el gestor de archivos usan **autoridades distintas**, así que el mismo archivo no coincidía. Arreglo en tres piezas: `fileNameOf` (nombre+extensión de una URI sin consultar al proveedor), `isSameComicFile` (nombre+extensión **y tamaño** cuando ambos lo informan), y en `FolderSync` **adopción** de la URI escaneada cuando se detecta un gemelo cross-provider. *Lección: deduplicación requiere una identidad comparable entre proveedores.*

**P36. ¿Qué es `documentKey`?**
Clave de identidad de un archivo = `autoridad/identificadorDocumento` (`DocumentsContract.getDocumentId`). Identifica de forma única un documento **dentro de un proveedor**; por eso no sirve para cruzar proveedores (P35).

**P37. ¿Qué seguridad tiene el escaneo de carpetas?**
Solo consulta **metadatos** (nunca lee el contenido de los cómics), y tiene tope `MAX_DOCUMENTS_VISITED = 1000` para no recorrer árboles infinitos. La carpeta la elige el usuario con el picker del sistema.

### F. Dominio (CBR/CBZ)

**P38. ¿Qué es un CBZ y un CBR?**
CBZ = ZIP con imágenes ordenadas (páginas); CBR = RAR con lo mismo. El lector normaliza ambos a una lista ordenada de imágenes (`ComicArchiveReader`), filmando por extensión de imagen y descartando directorios.

**P39. ¿Por qué `unrar-android` (NDK) si el ZIP va con la JDK?**
ZIP está implementado en la JDK (`java.util.zip.ZipFile`); **RAR es propietario** y no existe implementación oficial en Java/Android. `unrar-android` es una librería nativa (C++ vía JNI) que además soporta **RAR5**, formato que las implementaciones puras antiguas no leen.

**P40. ¿Por qué copias el archivo a `cacheDir` en vez de leer la URI?**
La API de ZIP/RAR exige un `File` con lectura aleatoria; la URI de un proveedor (posiblemente remoto) no la ofrece de forma eficiente. La copia a `cacheDir/reader_temp_<id>` da rendimiento y desacoplamiento; la caché la limpia el sistema automáticamente.

**P41. ¿Cómo cuentas las páginas sin cargar todo el cómic?**
Se abren las entradas del archivo y se filtran las imágenes (`isImageFile`) — leer **metadatos del archivo**, no decodificar píxeles. La portada se extrae de la primera entrada y se guarda como archivo aparte (`coverFilePath`).

**P42. ¿Por qué tres intent-filters?** *(trampa técnica)*
Por la semántica de combinación de `<data>`: dentro de un mismo filter, atributos de tipos distintos se combinan de forma restrictiva, y los gestores reportan MIME inconsistentes. Se cubren los tres casos: MIME del cómic, extensión+URI con MIME genérico, y solo extensión. Verificado con `cmd package query-activities` en 5 escenarios.

### G. UI/UX

**P43. ¿Qué es ViewBinding y qué te aporta vs `findViewById`?**
Genera una clase tipada por layout (`FragmentLibraryBinding`) con referencias seguras a las vistas: sin casts, sin `findViewById` (costoso en runtime), detección de errores **en compilación**. Se accede con `binding.xxx` y se anula en `onDestroyView`.

**P44. ¿Cómo aplicas la identidad visual sin repetir código?**
Fuente única **Poppins** definida en `res/font/poppins.xml` + **overrides de estilo** en `styles.xml` para los componentes Material: toda la app hereda la fuente **desde el tema**, sin `fontFamily` en cada XML (DRY). Color `#F2CB05` como primario del tema.

**P45. ¿Qué es un intent-filter?**
Regla declarativa en el manifest que le dice al sistema: *"esta activity puede manejar estos intents"*. El sistema resuelve los intents contra todos los filters instalados (action + category + data). Así PocketReader aparece al abrir un `.cbz` desde cualquier gestor.

**P46. ¿Cómo funciona el zoom sin sacrificar el cambio de página?**
PhotoView maneja el **pellizco** (escala) sobre la imagen; el deslizar horizontal lo resuelve el `ViewPager2` para pasar página; el **toque simple** alterna las barras mediante un listener sobre el RecyclerView interno del ViewPager2 (`ReaderActivity.kt:141`). Tres gestos, tres handlers sin conflicto.

**P47. ¿Qué problema tuvo el chip "Ver Todo" y cómo lo resolviste?** *(caso de estudio)*
Arbitraje re-entrante: corregir la selección **dentro del listener** re-disparaba el listener (2–3 filtrados/guardados por toque, rebote visual) sin cambiar el resultado. Solución: eliminar el chip (su función "sin filtros = mostrar todo" ya era implícita en `applyFilters`), simplificar el listener a una pasada, migrar selecciones viejas vía `KNOWN_FILTER_IDS` y **no enviar** `submitList` si la lista no cambió. *Enunciado técnico: re-entrancia de listeners + trabajo redundante.*

### H. Proceso y calidad

**P48. ¿Cómo pruebas la app?** → Ver **Parte 3, §3** (respuesta honesta + plan de pruebas).

**P49. ¿Qué herramientas usas para depurar?**
`adb` (instalar, `am start`, `logcat` para ver `FATAL`/excepciones, `screencap` para evidencia visual), `cmd package query-activities` para verificar resolución de intents, y logs propios con etiqueta `POCKET_READER`. En Android Studio: Layout Inspector y breakpoints.

**P50. ¿Cómo gestionas errores en producción?**
Try/catch en los puntos de riesgo (archivos, red, BD) con mensajes al usuario en español; nunca crashes por un archivo malo. Los `Log.w`/`Log.i` con la etiqueta común `POCKET_READER` facilitan filtrar en `logcat`.

**P51. ¿Cuáles son las deudas técnicas conocidas?**
1) Sin `ViewModel` (§2.2), 2) sin `WorkManager`, 3) sin pruebas automatizadas, 4) `fallbackToDestructiveMigration` + `exportSchema=false`, 5) dependencias sin uso, 6) sin DI/NavHost/Repository formales. **Decirlas proactivamente demuestra criterio de ingeniería.**

---

## 11. Tabla de evidencias (archivo → símbolo → concepto)

| Concepto técnico | Archivo | Símbolo / línea |
|---|---|---|
| Singleton + hilo seguro | `data/local/AppDatabase.kt` | `getDatabase()`, `@Volatile`, `synchronized` (:17-47) |
| Migración SQLite | `data/local/AppDatabase.kt` | `MIGRATION_4_5` (:22-26) |
| Fallback destructivo | `data/local/AppDatabase.kt` | `fallbackToDestructiveMigration(true)` (:41) |
| Entidad / esquema | `data/local/ComicBook.kt`, `DailyStat.kt` | `@Entity(tableName = …)` |
| DAO / CRUD / Flow | `data/local/ComicDao.kt` | `insertComic` `REPLACE`, `getAllComics(): Flow` |
| Update mínimo | `data/local/ComicDao.kt` | `updateCurrentPage` (:28) |
| Agregado en SQL | `data/local/StatsDao.kt` | `getTotalPagesRead(): Flow<Int?>` |
| Corrutina en I/O | `utils/ComicExtractor.kt`, `FolderSync.kt`, `data/network/RssParser.kt` | `withContext(Dispatchers.IO)` (:43/:46/:20) |
| Scope ligado a la vista | `ui/library/LibraryFragment.kt` | `viewLifecycleOwner.lifecycleScope.launch` (:235) |
| Paralelismo async/await | `ui/statistics/StatisticsFragment.kt` | `async { }` ×4 + `await()` (:99-133) |
| Ciclo de vida del lector | `ui/reader/ReaderActivity.kt` | `onPause → saveProgressToDatabase()` (:470-478) |
| Inmersivo | `ui/reader/ReaderActivity.kt` | `hideSystemUI()` `WindowInsetsControllerCompat` (:544) |
| Toque único alterna barras | `ui/reader/ReaderActivity.kt` | `viewPager.getChildAt(0)?.setOnClickListener` (:141) |
| Copia a caché | `utils/ComicExtractor.kt` | `tempFileFor` → `cacheDir/reader_temp_<id>` (:21) |
| Estrategia ZIP/RAR | `utils/ComicArchiveReader.kt` | `ZipFile` / `RarFile` (:15/:23) |
| Escaneo SAF acotado | `utils/ComicFolderScanner.kt` | `MAX_DOCUMENTS_VISITED = 1000` (:20) |
| Identidad cross-provider | `utils/ComicFolderScanner.kt` | `documentKey`, `fileNameOf`, `isSameComicFile` |
| Sincronización 2 fases | `utils/FolderSync.kt` | `sync()` fase 1 / 1b / 2 |
| Apertura desde gestor | `ui/main/MainActivity.kt` | `openComicFromIntent()` (:516), `onNewIntent` (:526) |
| Deduplicación | `ui/main/MainActivity.kt` | `findExistingComic()`, `queryFileSize()` |
| Pickers SAF | `ui/main/MainActivity.kt` | `filePickerLauncher` (:49), `folderPickerLauncher` (:59) |
| Speed dial animado | `ui/main/MainActivity.kt` | `toggleSpeedDial()`, `STAGGER_MS` (:194, :395) |
| Navegación por transacciones | `ui/main/MainActivity.kt` | `loadFragment()` `replace` (:398-402) |
| Estado sobreviviente | `ui/main/MainActivity.kt` | `onSaveInstanceState` (:377) |
| Permisos `USER_FIXED` | `utils/StoragePermission.kt` | diálogo propio → Ajustes (:10-20) |
| Intent-filters CBR/CBZ | `app/src/main/AndroidManifest.xml` | 3 `ACTION_VIEW` (:32-88) |
| Offline-first RSS | `data/network/RssParser.kt` | `CACHE_PREFS = "news_cache"` (:16) |
| Filtros sin re-entrancia | `ui/library/LibraryFragment.kt` | `applyFilters()` (:420), guard `submitList` (:496) |
| Migración de filtros | `ui/library/LibraryFragment.kt` | `KNOWN_FILTER_IDS`, `restoreSavedFilters()` |
| DiffUtil | `ui/main/ComicLibraryAdapter.kt` | `ListAdapter` + `ComicDiffCallback` |
| Preferencias observables | `data/local/ReaderPreferences.kt` | DataStore `reader_settings` (:15) |
| Tema oscuro | `utils/ThemeHelper.kt` | `AppCompatDelegate.MODE_NIGHT_*` |
| Poppins por tema | `res/font/poppins.xml`, `res/styles.xml` | overrides `Widget.Material3.*` |
| Shimmer / skeleton | `res/layout/fragment_home.xml`, `ui/home/HomeFragment.kt` | `shimmerNews` (:263 / :115) |
| Calendario de stats | `res/layout/fragment_statistics.xml` | `CalendarView` + `dayBinder` |
| Desugaring `java.time` | `app/build.gradle.kts` | `isCoreLibraryDesugaringEnabled` (:29) |
| KSP (Room) | `app/build.gradle.kts` | `alias(libs.plugins.ksp)` (:4) |

---

## 12. Hoja de ruta de arquitectura (evolución incremental)

Orden propuesto, cada paso **independiente y testeable**:

1. **Limpieza de dependencias** — quitar las 5 sin uso (§1); añadir `exportSchema = true` y retirar `fallbackToDestructiveMigration` tras escribir todas las rutas.
2. **`ViewModel` + `StateFlow`** — extraer el estado de pantalla de Fragments/Activities a `ViewModel`s (library, home, stats, reader). La UI colecciona `StateFlow`; sobrevive rotación sin re-ejecutar consultas. *Bajo riesgo: el flujo reactivo ya existe.*
3. **`Repository` formal** — `ComicRepository` (Room + SAF + extracción) y `NewsRepository` (red + caché), desacoplando la UI de Room/Archivos.
4. **`repeatOnLifecycle(STARTED)`** en todos los `collect` para no recolectar con la UI en background.
5. **`WorkManager`** para importaciones/sincronizaciones largas (sobreviven a muerte de proceso, con reintentos).
6. **Inyección de dependencias (Hilt)** — para poder sustituir DAOs por fakes en tests.
7. **Navegación con Jetpack Navigation** — reemplazar transacciones manuales por un `NavHost` con grafo y argumentos tipados.
8. **Paging 3** si la biblioteca crece (listas paginadas con `Flow<PagingData>`).
9. **Pruebas** (ver Parte 3 §3): unitarias con JUnit + fakes, Room in-memory con Robolectric, UI con Espresso/Compose Test.
10. **Migración a Compose** (opcional, incremental) una vez establecida la capa de `ViewModel`.

---

# PARTE 2 — GLOSARIO DE VOCABULARIO TÉCNICO ESPECIALIZADO

*(Término — definición rigurosa — dónde aplica en PocketReader)*

### Arquitectura y patrones

1. **MVVM (Model-View-ViewModel)** — patrón donde la View observa un ViewModel que expone estado del Modelo, sin exponer la lógica de negocio. *En PocketReader: capa View + Modelo implementadas; capa ViewModel pendiente (§2.2).*
2. **ViewModel (Jetpack)** — objeto que sobrevive a rotaciones/muerte de configuración y almacena estado de UI. *Declarado en deps, no usado aún; nº1 del roadmap.*
3. **LiveData** — contenedor observable con conciencia de ciclo de vida. *Sin uso; sustituido por `Flow`.*
4. **StateFlow / SharedFlow** — flujo de estado (valor actual + actualizaciones) / flujo multicación. *Declarado el patrón con `Flow` de Room; formalización en el roadmap.*
5. **Flujo unidireccional (UDF)** — los datos fluyen modelo → vista; la vista emite eventos, no muta el modelo. *Aplicado en Room `Flow` → `submitList`.*
6. **Observer (patrón)** — suscriptor notificado cuando cambia el observable. *Base de todo el reactivo de la app.*
7. **Repository (patrón)** — capa que unifica fuentes de datos tras una API única. *Parcial: `FolderSync`, `RssParser` (§2.3).*
8. **DAO (Data Access Object)** — interfaz de acceso a datos aislada de la UI. *`ComicDao`, `StatsDao`.*
9. **Singleton** — clase con una única instancia global. *`AppDatabase.getDatabase()` con `@Volatile`+`synchronized`; `object` de Kotlin.*
10. **DI (inyección de dependencias)** — proviar dependencias desde fuera en vez de crearlas dentro. *No usado; `getDatabase(context)` cumple el rol a simple escala.*
11. **Hilt / Dagger** — frameworks de DI para Android. *Roadmap (habilita tests con fakes).*
12. **Patrón Strategy (Estrategia)** — algoritmos intercambiables tras una interfaz. *`ComicArchiveReader` bifurca ZIP/RAR.*
13. **Adapter** — traduce datos a vistas de una lista. *`ComicLibraryAdapter` (ListAdapter), `ComicPagerAdapter`.*
14. **ViewHolder** — referencia cacheada de vistas de un ítem (evita `findViewById` en scroll). *Ambos adapters.*
15. **DiffUtil** — algoritmo de diferencia entre listas para updates mínimos. *`ComicDiffCallback`.*
16. **DRY (Don't Repeat Yourself)** — no duplicar conocimiento. *Poppins vía tema, no por layout.*
17. **Separación de capas / SOLID** — organizar por responsabilidad; `Single Responsibility`. *Estructura `data/ui/utils`.*

### Ciclo de vida Android

18. **Ciclo de vida (Lifecycle)** — secuencia de estados `CREATED→STARTED→RESUMED→…→DESTROYED` de Activity/Fragment. *Usado para atar corrutinas y guardado de progreso.*
19. **`lifecycleScope`** — scope de corrutinas cancelado al destruir el componente. *`ReaderActivity`, `MainActivity`.*
20. **`viewLifecycleOwner.lifecycleScope`** — scope cancelado al destruir la **vista** del Fragment. *Todos los Fragments; evita fugas con `_binding = null`.*
21. **Fuga de memoria (memory leak)** — objeto vivo tras no deberlo, impidiendo su recolección. *Evitada con `onDestroyView → _binding = null`.*
22. **`onSaveInstanceState`** — persistencia de estado efímero ante muerte de proceso. *Flags de pickers (`MainActivity:377`).*
23. **`onNewIntent`** — entrega de un intent nuevo a una activity existente (`singleTask`). *Apertura desde gestor con app viva (`:526`).*
24. **ANR (Application Not Responding)** — bloqueo del hilo principal >5 s. *Evitado con `Dispatchers.IO`.*
25. **`installSplashScreen()`** — API SplashScreen instalada antes de crear la UI. *`MainActivity:95`.*
26. **Immersive mode** — ocultar barras del sistema para contenido a pantalla completa. *`hideSystemUI()` con `WindowInsetsControllerCompat`.*
27. **Insets / `WindowInsetsCompat`** — manejo de barras del sistema y muescas. *`setOnApplyWindowInsetsListener` (`MainActivity:125`).*
28. **ViewBinding** — clases tipadas generadas por layout. *`binding` en todas las pantallas.*

### Persistencia

29. **SQLite** — base de datos relacional embebida en Android. *Subyacente de Room.*
30. **Room** — ORM oficial de Android sobre SQLite (verificación en compilación, `Flow`, migraciones). *BD `pocketreader_database` v5.*
31. **ORM** — mapeo objeto-relacional (`@Entity` = tabla, campos = columnas). *`ComicBook`, `DailyStat`.*
32. **Entidad (Entity)** — clase mapeada a una tabla. *`@Entity(tableName = "comics_table")`.*
33. **PK (Primary Key)** — identificador único de fila. *`id` autoincremental; `date` en stats.*
34. **Migración** — transformación de esquema entre versiones conservando datos. *`MIGRATION_4_5` (ALTER TABLE).*
35. **`fallbackToDestructiveMigration`** — permite recrear la BD si no hay ruta de migración. *Presente; riesgo explicado (§4.3).*
36. **`exportSchema`** — exportar JSON del esquema por versión (para testear migraciones). *`false` (deuda conocida).*
37. **CRUD** — Create/Read/Update/Delete. *ComicDao completo.*
38. **`OnConflictStrategy.REPLACE`** — sustituir fila existente al insertar. *`insertComic`, `insertDailyStat`.*
39. **SharedPreferences** — almacenamiento clave-valor XML. *`PocketReaderPrefs`, caché `news_cache`.*
40. **DataStore** — almacenamiento clave-valor reactivo (`Flow`), sucesor moderno de SharedPreferences. *`reader_settings` (preferencias del lector).*
41. **Migración de datos de preferencias** — reinterpretar claves antiguas tras cambiar el modelo. *`KNOWN_FILTER_IDS` / `KEY_FILTER_ID` → `KEY_FILTER_IDS`.*

### Concurrencia

42. **Corrutina** — unidad de ejecución suspendible gestionada por Kotlin. *Todo el I/O de la app.*
43. **`suspend`** — función que puede pausar/reanudarse sin bloquear el hilo. *DAOs, `fetchNews`, `FolderSync.sync`.*
44. **Dispatcher** — define el hilo/pool donde corre la corrutina. *`Dispatchers.IO` (I/O), `Dispatchers.Main` (UI).*
45. **`withContext`** — cambia el dispatcher para un bloque y vuelve al original. *Patrón IO → Main.*
46. **Scope** — dueño de las corrutinas; al destruirse, las cancela. *`lifecycleScope`, `viewLifecycleOwner.lifecycleScope`.*
47. **`async` / `await`** — corrutina con resultado futuro (`Deferred`). *4 consultas en paralelo en estadísticas.*
48. **`Flow`** — secuencia asíncrona de valores emitidos a lo largo del tiempo. *`getAllComics(): Flow<List<…>>`.*
49. **`collect` / `collectLatest`** — suscribirse a un Flow (descartando valores obsoletos en `collectLatest`). *Preferencias del lector.*
50. **`Dispatchers.IO` vs `Default` vs `Main`** — pool de I/O vs cómpúto vs hilo de UI. *IO para archivos/red/BD.*
51. **Hilo principal (UI thread)** — hilo que dibuja; solo ahí se tocan vistas. *Respeta con `withContext(Main)`.*
52. **`GlobalScope` (a evitar)** — scope global sin dueño; causa fugas y crashes. **No usado en el proyecto.**

### Red y archivos

53. **SAF (Storage Access Framework)** — framework de pickers con permisos de URI persistente. *Selección de cómics y carpetas.*
54. **URI `content://`** — identificador de contenido ofrecido por un proveedor. *`filePath` en la BD.*
55. **Proveedor (ContentProvider)** — fuente de documentos (almacenamiento, nube). *ExternalStorage, gestor de archivos.*
56. **`documentKey`** — clave `autoridad/idDocumento` de un archivo dentro de un proveedor. *Deduplicación.*
57. **`Intent` / `intent-filter`** — mensaje entre componentes / regla declarativa de manejo. *3 filters CBR/CBZ.*
58. **MIME type** — etiqueta de tipo de archivo (`application/x-cbz`). *Filters y validación.*
59. **`pathPattern`** — patrón de ruta para filtrar intents por extensión. *`.*\.cbz` en el manifest.*
60. **Permiso en runtime** — permiso solicitado al usuario durante la ejecución. *`StoragePermission`.*
61. **`USER_FIXED`** — negación fija: el sistema ya no pregunta. *Diálogo propio con Ajustes.*
62. **Scoped storage / medios seleccionados** — modelo Android 13+ de acceso parcial a medios. *`READ_MEDIA_VISUAL_USER_SELECTED`.*
63. **CBZ / CBR** — cómic empaquetado en ZIP / RAR. *Formatos soportados.*
64. **RAR5 / NDK** — formato RAR moderno; librería nativa C++ vía JNI. *`unrar-android`.*
65. **Caché de app (`cacheDir`)** — directorio temporal que el sistema puede vaciar. *Copia `reader_temp_<id>`.*
66. **RSS / XmlPullParser / HttpURLConnection** — feed, parser pull y cliente HTTP de la JDK. *Noticias de `HomeFragment`.*
67. **Offline-first** — serve contenido local primero; la red lo actualiza. *Caché `news_cache`.*
68. **Timeout** — límite de espera de red (5 s en `RssParser`). *Evita bloqueos eternos.*

### UI/UX

69. **Material Design 3** — sistema de diseño de Google. *Componentes (chips, FAB, bottom sheets).*
70. **`ChipGroup` / filtros combinables** — grupo de chips con selección múltiple (unión). *Biblioteca (sin "Ver Todo", §8.4).*
71. **Speed dial** — FAB que despliega acciones secundarias. *Importar/sincronizar.*
72. **Bottom sheet** — panel inferior modal. *Opciones de cómic, ajustes del lector.*
73. **Pull-to-refresh** — gesto de arrastrar para recargar. *`SwipeRefreshLayout`.*
74. **Skeleton / Shimmer** — esqueleto animado mientras carga el contenido. *Noticias.*
75. **`ViewPager2`** — carrusel horizontal basado en RecyclerView. *Páginas del cómic.*
76. **Zoom por pellizco (pinch-to-zoom)** — escala de imagen con dos dedos. *PhotoView en el lector.*
77. **Paleta / identidad visual** — color y tipografía de marca. *`#F2CB05` + Poppins.*
78. **Tipografía heredada del tema** — fuente aplicada vía `styles.xml`, no por XML. *Poppins (DRY).*
79. **Toast / diálogo / snackbar** — avisos efímeros y modales. *Éxito/error de importación, permisos.*
80. **Rendimiento de scroll / jank** — tirones por trabajo en el hilo de UI. *Evitado con IO + DiffUtil + guard de `submitList`.*
81. **Re-entrancia de listeners** — un listener que dispara de nuevo su propio evento. *Bug del chip "Ver Todo" (§8.4).*

### Calidad y proceso

82. **KSP (Kotlin Symbol Processing)** — procesador de anotaciones en compilación. *Genera el código de Room.*
83. **Desugaring** — usar APIs modernas de Java en versiones Android viejas. *`java.time` con `minSdk 24`.*
84. **`minSdk` / `targetSdk` / `compileSdk`** — mínimo compatible / comportamiento moderno / SDK de compilación. *24 / 37 / 37.*
85. **Debug vs Release build** — APK de desarrollo (firmado debug) vs optimizado. *`app-debug.apk`.*
86. **adb (Android Debug Bridge)** — puente de línea de comandos con el dispositivo. *Instalar, `logcat`, `screencap`, `am start`.*
87. **`logcat` / logging** — registro de eventos para depurar. *Etiqueta `POCKET_READER`.*
88. **Unit test / UI test (Espresso)** — pruebas de lógica / de interfaz. *Plan en Parte 3 §3.*
89. **Room in-memory / Robolectric** — BD real en memoria para tests / entorno Android simulado en JVM. *Plan de pruebas.*
90. **WorkManager** — trabajo persistente con reintentos que sobrevive al proceso. *Roadmap para importaciones largas.*

---

# PARTE 3 — ESTRATEGIA DE RESPUESTA (ANTI-TRAMPA)

## 1. Cómo responder (actitud y estructura)

1. **Responde en 3 pasos:** *qué es* (definición técnica precisa) → *dónde está en mi código* (archivo + símbolo) → *por qué lo elegí yo* (justificación). Esa estructura demuestra dominio y evita divagaciones.
2. **Usa el vocabulario de la Parte 2** con naturalidad: "la fuente de verdad es un `Flow` de Room que se colecciona en el `viewLifecycleOwner.lifecycleScope`" suena muy distinto a "se actualiza solo".
3. **Cita evidencia localizable:** *"está en `AppDatabase.kt:22`, el `MIGRATION_4_5`"*. Si no recuerdas la línea, nombra el símbolo; el docente puede buscarlo.
4. **No tengas miedo de admitir límites** (§9.3). Un candidato que dice *"esto no lo hice y esta es la razón técnica"* transmite más seguridad que uno que improvisa.
5. **Convierte cada debilidad en decisión + mejora:** *"no usé ViewModel, aquí está por qué y así lo migraría"*.

## 2. Las 5 preguntas más probables y su respuesta-resumen

1. **"¿Esto es MVVM?"** → *"Es arquitectura por capas con flujo reactivo unidireccional: implemento el patrón Observer con `Flow` de Room, pero **no** la capa ViewModel; es una deuda acotada con migración planificada a `ViewModel + StateFlow`."*
2. **"¿Por qué `fallbackToDestructiveMigration`?"** → *"Solo actúa cuando **no existe** migración entre versiones; la v4→v5 está escrita (`MIGRATION_4_5`) y conserva los datos. En producción lo retiraría escribiendo todas las rutas."*
3. **"¿Dónde están tus pruebas?"** → **Ver §3 de esta parte.** No digas "no las necesito".
4. **"¿Qué dependencias no usas?"** → *"Cinco: `lifecycle-viewmodel`, `lifecycle-livedata`, `MPAndroidChart`, `zip4j` y `preference-ktx`; las declaré en la fase de exploración y el código final prescindió de ellas (el CBZ va con `java.util.zip`, las estadísticas con CalendarView). Es limpieza pendiente de una línea cada una."*
5. **"¿Por qué dos sistemas de preferencias?"** → *"Semántica: `SharedPreferences` para estado leído una vez, DataStore para preferencias observables como `Flow` que reaccionan en caliente en el lector."*

## 3. Pruebas: la respuesta honesta y completa

**Di lo que es verdad, en este orden:**

> *"La verificación del proyecto se hizo de forma **manual e integral** en un dispositivo real (instalación, flujos de importación CBR/CBZ desde el gestor, sincronización de carpetas, filtros, lector y estadísticas), con verificación de estabilidad por `logcat` (sin excepciones ni `FATAL`) y de resolución de intents con `cmd package query-activities`. **No hay suites automatizadas en el repositorio** — se tomó la decisión de priorizar la funcionalidad del dominio, y **aquí está el plan de pruebas que aplicaría**:"*

**Plan de pruebas (memoriza las tres capas):**

1. **Unitarias (JUnit + kotlinx-coroutines-test + fakes):** lógica pura sin Android — `ComicFolderScanner.isSameComicFile` (casos: mismo nombre+tamaño, distinto tamaño, distinta extensión), `ComicArchiveHelper.isImageFile`, filtros de `LibraryFragment` (combinaciones de chips, migración de `KNOWN_FILTER_IDS`), `RssParser` sobre XML de ejemplo.
2. **Persistencia (Room in-memory + Robolectric):** `AppDatabase` en memoria — insertar/leer/actualizar, `MIGRATION_4_5` con `MigrationTestHelper` (requiere `exportSchema = true`), y que `getAllComics()` emite tras un `updateComic` (prueba del flujo reactivo).
3. **UI (Espresso):** abrir biblioteca → filtrar → comprobar la cuadrícula; importar archivo falso → ver el toast de éxito/error; toque en el lector → alternar barras; rotación de pantalla → conservar filtros.

**Regla de oro:** nunca digas *"no hacen falta pruebas"* ni *"las pruebas las dejé para después"* sin añadir el plan anterior. Decir *"prioricé el dominio con verificación manual y este es el plan de automatización"* es honesto y profesional.

## 4. Qué NO afirmar (errores que se pagan caros)

| ❌ No digas | ✅ Di en su lugar |
|---|---|
| "La app sigue MVVM" | "Sigue una arquitectura por capas con patrón Observer reactivo; la capa ViewModel está pendiente" |
| "Tiene pruebas unitarias" | "Verificación manual en dispositivo + plan de pruebas definido (Parte 3 §3)" |
| "El fallback borra datos solo a veces" | "El fallback solo se activa sin ruta de migración; la v4→v5 está escrita y conserva datos" |
| "Room es una base de datos" | "Room es un ORM sobre SQLite" |
| "Usamos hilos para no bloquear" | "Usamos corrutinas con `Dispatchers.IO` para I/O, con scopes atados al ciclo de vida" |
| "El permiso da acceso a los archivos" | "SAF da acceso vía permisos de URI; el permiso de medios es solo de cortesía" |
| "MVVM = ViewModel + XML" | "MVVM es patrón; ViewModel es su componente de estado; ViewBinding es solo acceso a vistas" |
| "Las dependencias están todas usadas" | "Cinco declaradas sin uso, con la razón de cada una (tabla §1)" |
| "Comprimimos el cómic" | "Leemos el contenedor ZIP/RAR y extraemos las imágenes de página" |
| "La app funciona sin internet" | "El lector y la biblioteca son 100 % locales; solo las noticias requieren red, con caché offline" |

## 5. Repetición final (los 6 mensajes que deben quedar)

1. **Arquitectura por capas** con **flujo reactivo unidireccional** (Room `Flow` → `lifecycleScope` → `ListAdapter`); capa `ViewModel` pendiente y planificada.
2. **Room/SQLite con migración explícita** (`MIGRATION_4_5`) y el fallback explicado con precisión.
3. **Corrutinas con scopes atados al ciclo de vida** (`viewLifecycleOwner.lifecycleScope`), `Dispatchers.IO` para I/O, `async/await` para paralelismo — **sin `GlobalScope`, sin fugas**.
4. **SAF como mecanismo real de archivos**, permisos solo de cortesía, flujo `USER_FIXED` con diálogo propio.
5. **Dominio CBR/CBZ sólido:** lectura ZIP con la JDK + RAR con librería nativa NDK, copia a `cacheDir`, 3 intent-filters verificados, deduplicación cross-provider por nombre+tamaño.
6. **Calidad:** verificación manual rigurosa en dispositivo + deudas técnicas conocidas + hoja de ruta incremental (ViewModel, Repository, Hilt, WorkManager, pruebas).
