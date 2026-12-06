# pico y Bloque

Juego de minería y construcción en 2D, estilo pixel art, para navegador y Android.

- **Jugar en el navegador:** https://lalupadiariaoficial-debug.github.io/pico-y-bloque/
- Todo el juego está en `index.html` (HTML + JavaScript, sin dependencias).

## App Android (`android/`)

La app lleva el juego dentro y funciona sin conexión. Al abrirse consulta
`version.json` en GitHub Pages; si `version` es mayor que la que tiene, descarga
los archivos de `files`, comprueba que estén completos y ofrece cargarlos.

### Publicar una actualización del juego
1. Cambiar `index.html`.
2. Subir en 1 el número `version` de `version.json`.
3. Subir los cambios a `main`. La app la descargará la próxima vez que se abra.

Si un cambio necesita una app nueva (cambios en `android/`), subir `versionCode`
en `android/app/build.gradle` y poner ese número en `minApk` de `version.json`.

### Compilar el APK
Necesita el SDK de Android (plataforma 36) y la firma en `../android-firma/`
(no se sube al repositorio).

    cd android && gradle assembleRelease
