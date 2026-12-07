//! Возможности бэкенда, определённые адаптером.
//!
//! ## Зачем флаг на каждую возможность
//!
//! `wgpu` даёт один код на DX12, Vulkan, Metal и WebGPU, но набор возможностей
//! у них разный. Клиент обязан спрашивать адаптер, а не предполагать: иначе
//! на OpenGL включится compute-отсечение, которое там не работает, и игрок
//! увидит пустой экран без сообщения.
//!
//! ## Почему `BTreeMap`, а не `HashMap`
//!
//! Набор возможностей попадает в отчёт бенчмарка. Упорядоченный обход делает
//! отчёт воспроизводимым: иначе два прогона на одном железе дают разные файлы,
//! и сравнение превращается в шум.

use std::collections::BTreeMap;

/// Что умеет конкретный адаптер.
#[derive(Debug, Clone, PartialEq, Eq, Default)]
pub struct BackendCapabilities {
    /// Инстансинг: без него все корабли рисуются отдельными вызовами.
    pub instancing: bool,
    /// Отсечение на GPU. На OpenGL и WebGL2 может отсутствовать.
    pub compute_culling: bool,
    /// Непрямая отрисовка. Требует compute-путей, поэтому часто идёт в паре.
    pub indirect_drawing: bool,
    /// GPU-таймеры: без них метрики кадра остаются `None`, а не нулём.
    pub gpu_timestamps: bool,
    /// Аппаратное отсечение по глубине.
    pub occlusion: bool,
    /// Прочие возможности по имени: расширяется без правки структуры.
    pub features: BTreeMap<String, bool>,
}

impl BackendCapabilities {
    /// Самый скромный набор: всё выключено, кроме обязательного инстансинга.
    ///
    /// Такой набор обязан работать везде, включая WebGL2. Клиент, который
    /// не смог определить возможности, не должен включать эффекты наугад.
    pub fn minimal() -> Self {
        Self {
            instancing: true,
            ..Self::default()
        }
    }

    /// Включена ли возможность по имени.
    ///
    /// Сначала ищется в известных полях, затем в свободном наборе: вызывающий
    /// не обязан знать, откуда пришёл флаг.
    pub fn supports(&self, name: &str) -> bool {
        match name {
            "instancing" => self.instancing,
            "compute_culling" => self.compute_culling,
            "indirect_drawing" => self.indirect_drawing,
            "gpu_timestamps" => self.gpu_timestamps,
            "occlusion" => self.occlusion,
            other => self.features.get(other).copied().unwrap_or(false),
        }
    }

    /// Включить возможность по имени.
    pub fn enable(&mut self, name: &str) {
        match name {
            "instancing" => self.instancing = true,
            "compute_culling" => self.compute_culling = true,
            "indirect_drawing" => self.indirect_drawing = true,
            "gpu_timestamps" => self.gpu_timestamps = true,
            "occlusion" => self.occlusion = true,
            other => {
                self.features.insert(other.to_string(), true);
            }
        }
    }

    /// Безопасно ли включать путь, требующий набора [required].
    ///
    /// Отдельный метод, а не цепочка `if` в рендерере: проверка живёт в одном
    /// месте, и её видно в тестах.
    pub fn satisfies(&self, required: &[&str]) -> bool {
        required.iter().all(|name| self.supports(name))
    }
}
