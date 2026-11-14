# Шрифты Rust-клиента

`Canada1500-Regular.ttf` — копия `ui-web/public/fonts/Canada1500-Regular.ttf`
(та же, что в `render-lwjgl/src/main/resources/fonts/`).

- **Лицензия:** CC0 / public domain (см. `docs/ASSET-LICENSES.md`).
- **Зачем копия:** Rust-клиент собирается отдельно от Gradle-модулей и
  ресурсов LWJGL; путь через `render-lwjgl` сделал бы сборку зависимой от
  структуры репозитория.
- **Покрытие:** латиница, кириллица, типографские знаки. Тест
  `crates/wgpu-renderer/tests/font_probe.rs` падает, если покрытие
  потеряется.
- **Не редактировать:** атлас строится при запуске из исходного TTF;
  сгенерированных текстур в репозитории нет.
