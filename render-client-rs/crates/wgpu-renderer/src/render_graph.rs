//! Граф кадра: ресурсы, узлы и детерминированный порядок выполнения.
//!
//! ## Зачем граф, если проходы уже идут по порядку
//!
//! Сейчас `renderer.rs` вызывает проходы вручную, и порядок держится на
//! комментарии. Любой новый проход (тени, HDR, post) легко вставить между
//! чужими записями и получить гонку или мигание. Граф фиксирует контракт:
//! узел объявляет, какие ресурсы он читает и пишет, а планировщик сам
//! выводит зависимости и стабильный топологический порядок.
//!
//! ## Модель ресурсов
//!
//! * `Transient` — ресурс живёт один кадр, у него ровно один писатель.
//!   Поэтому два писателя одного transient-ресурса — ошибка, а не повод
//!   угадывать порядок. Освободившиеся после последнего чтения transient-
//!   ресурсы можно совмещать по памяти (`can_alias`).
//! * `External` — ресурс принадлежит рендереру (swapchain, depth, история).
//!   Его пишут несколько проходов через load/store, поэтому несколько
//!   писателей допустимы. Использования external-ресурса сериализуются в
//!   порядке объявления узлов: это сохраняет зафиксированный порядок
//!   проходов и не даёт графу переставить load/store местами.
//!
//! ## Исполнение
//!
//! `RenderNode` хранит не замыкание, а `pass_index` — индекс в таблице
//! диспетчеризации рендерера. Так граф остаётся `Clone + Debug`, его можно
//! валидировать без GPU и перестраивать на кадр без захвата `Device`.
//!
//! ## Детерминизм
//!
//! Топологическая сортировка использует `BTreeSet` готовых узлов и всегда
//! выбирает узел с меньшим номером вставки. Узлы без зависимостей идут в
//! порядке добавления, а не в порядке `HashMap`.

use std::collections::BTreeSet;
use std::fmt;

use wgpu::TextureFormat;

/// Индекс ресурса в графе. Создаётся только строителем графа.
#[derive(Clone, Copy, Debug, PartialEq, Eq, PartialOrd, Ord, Hash)]
pub struct ResourceId(usize);

impl ResourceId {
    /// Позиция ресурса в порядке объявления.
    pub fn index(self) -> usize {
        self.0
    }
}

impl fmt::Display for ResourceId {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        write!(f, "#{}", self.0)
    }
}

/// Индекс узла в порядке добавления.
#[derive(Clone, Copy, Debug, PartialEq, Eq, PartialOrd, Ord, Hash)]
pub struct NodeId(usize);

impl NodeId {
    /// Позиция узла в порядке добавления.
    pub fn index(self) -> usize {
        self.0
    }
}

impl fmt::Display for NodeId {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        write!(f, "#{}", self.0)
    }
}

/// Размер transient-текстуры.
///
/// `Target` означает «как текущая цель кадра»: для offscreen-рендерера это
/// его текстура, для окна — swapchain. Конкретный размер подставляет
/// аллокатор при выполнении плана.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum TextureExtent {
    /// Фиксированный размер в текселях.
    Fixed { width: u32, height: u32 },
    /// Размер совпадает с текущей целью кадра.
    Target,
}

/// Описание ресурса. Формат и размер нужны аллокатору; граф использует их
/// только для проверки корректности и совместимости при алиасинге.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum ResourceKind {
    /// Текстура с форматом и размером.
    Texture {
        format: TextureFormat,
        extent: TextureExtent,
    },
    /// Буфер заданного размера в байтах.
    Buffer { size: u64 },
}

impl ResourceKind {
    fn is_texture(self) -> bool {
        matches!(self, Self::Texture { .. })
    }
}

/// Время жизни ресурса относительно кадра.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum ResourceLifetime {
    /// Создаётся и освобождается внутри одного кадра. Один писатель.
    Transient,
    /// Владелец — рендерер; ресурс переживает кадр. Нескольких писателей
    /// можно сериализовать через load/store.
    External,
}

/// Именованное описание ресурса.
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct ResourceDesc {
    name: String,
    kind: ResourceKind,
    lifetime: ResourceLifetime,
}

impl ResourceDesc {
    /// Transient-текстура фиксированного размера.
    pub fn transient_texture(
        name: impl Into<String>,
        format: TextureFormat,
        width: u32,
        height: u32,
    ) -> Self {
        Self {
            name: name.into(),
            kind: ResourceKind::Texture {
                format,
                extent: TextureExtent::Fixed { width, height },
            },
            lifetime: ResourceLifetime::Transient,
        }
    }

    /// Transient-буфер заданного размера.
    pub fn transient_buffer(name: impl Into<String>, size: u64) -> Self {
        Self {
            name: name.into(),
            kind: ResourceKind::Buffer { size },
            lifetime: ResourceLifetime::Transient,
        }
    }

    /// Внешняя текстура: размер может следовать за целью кадра.
    pub fn external_texture(
        name: impl Into<String>,
        format: TextureFormat,
        extent: TextureExtent,
    ) -> Self {
        Self {
            name: name.into(),
            kind: ResourceKind::Texture { format, extent },
            lifetime: ResourceLifetime::External,
        }
    }

    /// Внешний буфер.
    pub fn external_buffer(name: impl Into<String>, size: u64) -> Self {
        Self {
            name: name.into(),
            kind: ResourceKind::Buffer { size },
            lifetime: ResourceLifetime::External,
        }
    }

    /// Имя ресурса, уникальное в пределах графа.
    pub fn name(&self) -> &str {
        &self.name
    }

    /// Формат и размер.
    pub fn kind(&self) -> ResourceKind {
        self.kind
    }

    /// Время жизни.
    pub fn lifetime(&self) -> ResourceLifetime {
        self.lifetime
    }

    /// true, если ресурс создаётся графом на один кадр.
    pub fn is_transient(&self) -> bool {
        self.lifetime == ResourceLifetime::Transient
    }
}

/// Узел графа: имя, индекс прохода и объявленные зависимости по ресурсам.
///
/// `pass_index` — не порядок выполнения, а ключ для диспетчеризации в
/// рендерере. Порядок задаёт только граф.
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct RenderNode {
    name: String,
    pass_index: usize,
    reads: Vec<ResourceId>,
    writes: Vec<ResourceId>,
    dependencies: Vec<NodeId>,
    enabled: bool,
}

impl RenderNode {
    /// Узел с уникальным именем и индексом прохода.
    pub fn new(name: impl Into<String>, pass_index: usize) -> Self {
        Self {
            name: name.into(),
            pass_index,
            reads: Vec::new(),
            writes: Vec::new(),
            dependencies: Vec::new(),
            enabled: true,
        }
    }

    /// Добавить чтение ресурса.
    pub fn read(mut self, resource: ResourceId) -> Self {
        self.reads.push(resource);
        self
    }

    /// Добавить запись ресурса.
    pub fn write(mut self, resource: ResourceId) -> Self {
        self.writes.push(resource);
        self
    }

    /// Явная зависимость от другого узла, помимо зависимостей по ресурсам.
    pub fn after(mut self, node: NodeId) -> Self {
        self.dependencies.push(node);
        self
    }

    /// Включить или выключить узел. Выключенный узел не попадает в план,
    /// а его чтения и записи не участвуют в валидации.
    pub fn with_enabled(mut self, enabled: bool) -> Self {
        self.enabled = enabled;
        self
    }

    /// Выключить узел.
    pub fn disabled(self) -> Self {
        self.with_enabled(false)
    }

    /// Имя узла.
    pub fn name(&self) -> &str {
        &self.name
    }

    /// Индекс прохода для диспетчеризации.
    pub fn pass_index(&self) -> usize {
        self.pass_index
    }

    /// Ресурсы, которые узел читает.
    pub fn reads(&self) -> &[ResourceId] {
        &self.reads
    }

    /// Ресурсы, которые узел пишет.
    pub fn writes(&self) -> &[ResourceId] {
        &self.writes
    }

    /// Явные зависимости.
    pub fn dependencies(&self) -> &[NodeId] {
        &self.dependencies
    }

    /// Выполняется ли узел.
    pub fn is_enabled(&self) -> bool {
        self.enabled
    }
}

/// Ошибка построения или проверки графа.
#[derive(Clone, Debug, PartialEq, Eq)]
pub enum GraphError {
    /// Два ресурса с одинаковым именем.
    DuplicateResourceName(String),
    /// Два узла с одинаковым именем.
    DuplicateNodeName(String),
    /// Узел ссылается на ресурс, которого нет в графе.
    UnknownResource { node: String, resource: ResourceId },
    /// Узел ссылается на узел, которого нет в графе.
    UnknownDependency { node: String, dependency: NodeId },
    /// Некорректное имя или размер ресурса.
    InvalidResource { resource: String, reason: String },
    /// Некорректное имя узла.
    InvalidNode { node: String, reason: String },
    /// У transient-ресурса больше одного писателя.
    DuplicateWriter {
        resource: String,
        writers: Vec<String>,
    },
    /// Transient-ресурс читается, но никто его не пишет.
    MissingWriter { resource: String, reader: String },
    /// В графе есть цикл; перечислены узлы, не вошедшие в порядок.
    Cycle { nodes: Vec<String> },
    /// Порядок нарушает зависимость по ресурсу.
    OrderViolation {
        node: String,
        expected_before: String,
    },
}

impl fmt::Display for GraphError {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        match self {
            Self::DuplicateResourceName(name) => {
                write!(f, "duplicate resource name `{name}`")
            }
            Self::DuplicateNodeName(name) => write!(f, "duplicate node name `{name}`"),
            Self::UnknownResource { node, resource } => {
                write!(f, "node `{node}` references undeclared resource {resource}")
            }
            Self::UnknownDependency { node, dependency } => {
                write!(f, "node `{node}` depends on undeclared node {dependency}")
            }
            Self::InvalidResource { resource, reason } => {
                write!(f, "resource `{resource}` is invalid: {reason}")
            }
            Self::InvalidNode { node, reason } => {
                write!(f, "node `{node}` is invalid: {reason}")
            }
            Self::DuplicateWriter { resource, writers } => write!(
                f,
                "transient resource `{resource}` has multiple writers: {}",
                writers.join(", ")
            ),
            Self::MissingWriter { resource, reader } => write!(
                f,
                "transient resource `{resource}` is read by `{reader}` but has no writer"
            ),
            Self::Cycle { nodes } => write!(
                f,
                "render graph contains a cycle involving: {}",
                nodes.join(", ")
            ),
            Self::OrderViolation {
                node,
                expected_before,
            } => write!(f, "node `{node}` must run after `{expected_before}`"),
        }
    }
}

impl std::error::Error for GraphError {}

/// Интервал использования ресурса в упорядоченном плане.
///
/// Позиции — индексы в `RenderGraphPlan::nodes()`, а не номера вставки.
/// Два transient-ресурса с непересекающимися интервалами могут делить
/// память: к моменту первой записи второго первый уже никем не читается.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub struct ResourceLifetimeSpan {
    /// Первое использование (чтение или запись).
    pub first_use: usize,
    /// Последнее использование (чтение или запись).
    pub last_use: usize,
}

impl ResourceLifetimeSpan {
    /// Пересекаются ли интервалы. Соседние позиции считаются пересечением:
    /// на позиции `last_use` ресурс ещё нужен.
    pub fn overlaps(self, other: Self) -> bool {
        self.first_use <= other.last_use && other.first_use <= self.last_use
    }
}

/// Узел, прошедший сортировку, в порядке выполнения.
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct PlannedNode {
    id: NodeId,
    name: String,
    pass_index: usize,
    reads: Vec<ResourceId>,
    writes: Vec<ResourceId>,
}

impl PlannedNode {
    /// Номер узла в порядке добавления.
    pub fn id(&self) -> NodeId {
        self.id
    }

    /// Имя узла.
    pub fn name(&self) -> &str {
        &self.name
    }

    /// Индекс прохода для диспетчеризации.
    pub fn pass_index(&self) -> usize {
        self.pass_index
    }

    /// Читаемые ресурсы.
    pub fn reads(&self) -> &[ResourceId] {
        &self.reads
    }

    /// Записываемые ресурсы.
    pub fn writes(&self) -> &[ResourceId] {
        &self.writes
    }
}

/// Строитель графа. Ресурсы и узлы объявляются в детерминированном порядке.
#[derive(Clone, Debug, Default)]
pub struct RenderGraphBuilder {
    resources: Vec<ResourceDesc>,
    nodes: Vec<RenderNode>,
}

impl RenderGraphBuilder {
    /// Пустой граф.
    pub fn new() -> Self {
        Self::default()
    }

    /// Объявить ресурс. Имя должно быть уникальным и непустым.
    pub fn add_resource(&mut self, resource: ResourceDesc) -> Result<ResourceId, GraphError> {
        validate_resource(&resource)?;
        if self
            .resources
            .iter()
            .any(|existing| existing.name() == resource.name())
        {
            return Err(GraphError::DuplicateResourceName(
                resource.name().to_string(),
            ));
        }
        let id = ResourceId(self.resources.len());
        self.resources.push(resource);
        Ok(id)
    }

    /// Найти ресурс по имени.
    pub fn resource_id(&self, name: &str) -> Option<ResourceId> {
        self.resources
            .iter()
            .position(|resource| resource.name() == name)
            .map(ResourceId)
    }

    /// Добавить узел. Имя должно быть уникальным и непустым.
    ///
    /// Ссылки на ещё не объявленные ресурсы и узлы здесь не проверяются:
    /// это делает `build`, чтобы можно было объявлять узлы в любом порядке.
    pub fn add_node(&mut self, node: RenderNode) -> Result<NodeId, GraphError> {
        validate_node(&node)?;
        if self
            .nodes
            .iter()
            .any(|existing| existing.name() == node.name())
        {
            return Err(GraphError::DuplicateNodeName(node.name().to_string()));
        }
        let id = NodeId(self.nodes.len());
        self.nodes.push(node);
        Ok(id)
    }

    /// Объявленные ресурсы в порядке добавления.
    pub fn resources(&self) -> &[ResourceDesc] {
        &self.resources
    }

    /// Объявленные узлы в порядке добавления.
    pub fn nodes(&self) -> &[RenderNode] {
        &self.nodes
    }

    /// Проверить граф, не строя план.
    pub fn validate(&self) -> Result<(), GraphError> {
        validate_graph(&self.resources, &self.nodes).map(|_| ())
    }

    /// Проверить граф и вернуть упорядоченный план.
    pub fn build(self) -> Result<RenderGraphPlan, GraphError> {
        let validated = validate_graph(&self.resources, &self.nodes)?;
        Ok(RenderGraphPlan {
            nodes: validated.nodes,
            resources: self.resources,
            lifetimes: validated.lifetimes,
        })
    }
}

/// Готовый план: только включённые узлы в порядке выполнения и все
/// объявленные ресурсы.
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct RenderGraphPlan {
    nodes: Vec<PlannedNode>,
    resources: Vec<ResourceDesc>,
    lifetimes: Vec<Option<ResourceLifetimeSpan>>,
}

impl RenderGraphPlan {
    /// Узлы в порядке выполнения.
    pub fn nodes(&self) -> &[PlannedNode] {
        &self.nodes
    }

    /// Все объявленные ресурсы, включая неиспользованные.
    pub fn resources(&self) -> &[ResourceDesc] {
        &self.resources
    }

    /// Найти ресурс по имени.
    pub fn resource_id(&self, name: &str) -> Option<ResourceId> {
        self.resources
            .iter()
            .position(|resource| resource.name() == name)
            .map(ResourceId)
    }

    /// Transient-ресурсы в порядке объявления.
    pub fn transient_resources(&self) -> impl Iterator<Item = (ResourceId, &ResourceDesc)> + '_ {
        self.resources
            .iter()
            .enumerate()
            .filter(|(_, resource)| resource.is_transient())
            .map(|(index, resource)| (ResourceId(index), resource))
    }

    /// Имена узлов в порядке выполнения.
    pub fn ordered_names(&self) -> impl Iterator<Item = &str> + '_ {
        self.nodes.iter().map(PlannedNode::name)
    }

    /// Индексы проходов в порядке выполнения — вход для диспетчеризации.
    pub fn pass_indices(&self) -> Vec<usize> {
        self.nodes.iter().map(PlannedNode::pass_index).collect()
    }

    /// Найти узел плана по имени.
    pub fn node_by_name(&self, name: &str) -> Option<&PlannedNode> {
        self.nodes.iter().find(|node| node.name() == name)
    }

    /// Интервал использования ресурса. `None` — ресурс не используется
    /// включёнными узлами.
    pub fn lifetime(&self, resource: ResourceId) -> Option<ResourceLifetimeSpan> {
        self.lifetimes.get(resource.index()).copied().flatten()
    }

    /// Могут ли два transient-ресурса делить память.
    ///
    /// Проверяются только класс ресурса и непересекающиеся интервалы.
    /// Формат, размер и выравнивание — забота аллокатора; граф не обещает,
    /// что любая пара с `true` действительно уложится в один блок.
    pub fn can_alias(&self, left: ResourceId, right: ResourceId) -> bool {
        if left == right {
            return false;
        }
        let Some(left_desc) = self.resources.get(left.index()) else {
            return false;
        };
        let Some(right_desc) = self.resources.get(right.index()) else {
            return false;
        };
        if !left_desc.is_transient() || !right_desc.is_transient() {
            return false;
        }
        if left_desc.kind().is_texture() != right_desc.kind().is_texture() {
            return false;
        }
        match (self.lifetime(left), self.lifetime(right)) {
            (Some(left_span), Some(right_span)) => !left_span.overlaps(right_span),
            _ => false,
        }
    }

    /// Повторная проверка инвариантов плана. Нужна для debug-assert после
    /// построения и для планов, собранных вручную в тестах.
    pub fn validate(&self) -> Result<(), GraphError> {
        for (index, resource) in self.resources.iter().enumerate() {
            validate_resource(resource)?;
            if self.resources[..index]
                .iter()
                .any(|other| other.name() == resource.name())
            {
                return Err(GraphError::DuplicateResourceName(
                    resource.name().to_string(),
                ));
            }
        }

        let mut writer_positions: Vec<Vec<usize>> = vec![Vec::new(); self.resources.len()];
        for (position, node) in self.nodes.iter().enumerate() {
            validate_node_name(&node.name)?;
            if self.nodes[..position]
                .iter()
                .any(|other| other.name() == node.name)
            {
                return Err(GraphError::DuplicateNodeName(node.name.clone()));
            }

            let mut writes = BTreeSet::new();
            for resource in &node.writes {
                if resource.index() >= self.resources.len() {
                    return Err(GraphError::UnknownResource {
                        node: node.name.clone(),
                        resource: *resource,
                    });
                }
                writes.insert(resource.index());
            }
            for resource in &node.reads {
                if resource.index() >= self.resources.len() {
                    return Err(GraphError::UnknownResource {
                        node: node.name.clone(),
                        resource: *resource,
                    });
                }
            }
            for resource in writes {
                writer_positions[resource].push(position);
            }
        }

        for (resource_index, resource) in self.resources.iter().enumerate() {
            if resource.is_transient() && writer_positions[resource_index].len() > 1 {
                let writers = writer_positions[resource_index]
                    .iter()
                    .map(|&position| self.nodes[position].name.clone())
                    .collect();
                return Err(GraphError::DuplicateWriter {
                    resource: resource.name.clone(),
                    writers,
                });
            }
        }

        for (position, node) in self.nodes.iter().enumerate() {
            for resource in &node.reads {
                let resource_index = resource.index();
                let resource_desc = &self.resources[resource_index];
                if !resource_desc.is_transient() {
                    continue;
                }
                match writer_positions[resource_index].first() {
                    None => {
                        return Err(GraphError::MissingWriter {
                            resource: resource_desc.name.clone(),
                            reader: node.name.clone(),
                        })
                    }
                    Some(&writer) if writer > position => {
                        return Err(GraphError::OrderViolation {
                            node: node.name.clone(),
                            expected_before: self.nodes[writer].name.clone(),
                        })
                    }
                    _ => {}
                }
            }
        }

        // External-ресурс имеет одну версию на кадр. Все его использования
        // обязаны идти в порядке объявления узлов, иначе load/store
        // поменяются местами.
        for (resource_index, resource) in self.resources.iter().enumerate() {
            if resource.is_transient() {
                continue;
            }
            let mut previous: Option<(usize, &str)> = None;
            for node in &self.nodes {
                let uses = node
                    .reads
                    .iter()
                    .chain(node.writes.iter())
                    .any(|candidate| candidate.index() == resource_index);
                if !uses {
                    continue;
                }
                let insertion = node.id.index();
                if let Some((previous_insertion, previous_name)) = previous {
                    if insertion <= previous_insertion {
                        return Err(GraphError::OrderViolation {
                            node: node.name.clone(),
                            expected_before: previous_name.to_string(),
                        });
                    }
                }
                previous = Some((insertion, &node.name));
            }
        }

        Ok(())
    }
}

struct ValidatedGraph {
    nodes: Vec<PlannedNode>,
    lifetimes: Vec<Option<ResourceLifetimeSpan>>,
}

fn validate_resource(resource: &ResourceDesc) -> Result<(), GraphError> {
    let invalid = |reason: &str| GraphError::InvalidResource {
        resource: resource.name().to_string(),
        reason: reason.to_string(),
    };
    if resource.name().trim().is_empty() {
        return Err(invalid("name is empty"));
    }
    match resource.kind() {
        ResourceKind::Texture { extent, .. } => match extent {
            TextureExtent::Fixed { width, height } => {
                if width == 0 || height == 0 {
                    return Err(invalid("texture extent has a zero dimension"));
                }
            }
            TextureExtent::Target => {
                if resource.lifetime() == ResourceLifetime::Transient {
                    return Err(invalid(
                        "transient texture must have a fixed extent, not the frame target",
                    ));
                }
            }
        },
        ResourceKind::Buffer { size } => {
            if size == 0 {
                return Err(invalid("buffer size is zero"));
            }
        }
    }
    Ok(())
}

fn validate_node(node: &RenderNode) -> Result<(), GraphError> {
    validate_node_name(node.name())
}

fn validate_node_name(name: &str) -> Result<(), GraphError> {
    if name.trim().is_empty() {
        return Err(GraphError::InvalidNode {
            node: name.to_string(),
            reason: "name is empty".to_string(),
        });
    }
    Ok(())
}

fn validate_graph(
    resources: &[ResourceDesc],
    nodes: &[RenderNode],
) -> Result<ValidatedGraph, GraphError> {
    for (index, resource) in resources.iter().enumerate() {
        validate_resource(resource)?;
        if resources[..index]
            .iter()
            .any(|other| other.name() == resource.name())
        {
            return Err(GraphError::DuplicateResourceName(
                resource.name().to_string(),
            ));
        }
    }

    for (index, node) in nodes.iter().enumerate() {
        validate_node(node)?;
        if nodes[..index]
            .iter()
            .any(|other| other.name() == node.name())
        {
            return Err(GraphError::DuplicateNodeName(node.name().to_string()));
        }
        for resource in node.reads().iter().chain(node.writes()) {
            if resource.index() >= resources.len() {
                return Err(GraphError::UnknownResource {
                    node: node.name().to_string(),
                    resource: *resource,
                });
            }
        }
        for dependency in node.dependencies() {
            if dependency.index() >= nodes.len() {
                return Err(GraphError::UnknownDependency {
                    node: node.name().to_string(),
                    dependency: *dependency,
                });
            }
        }
    }

    let enabled: Vec<usize> = nodes
        .iter()
        .enumerate()
        .filter(|(_, node)| node.is_enabled())
        .map(|(index, _)| index)
        .collect();

    // Писатели transient-ресурсов среди включённых узлов. Порядок внутри
    // вектора — порядок добавления узлов.
    let mut writers: Vec<Vec<usize>> = vec![Vec::new(); resources.len()];
    for &node_index in &enabled {
        let unique_writes: BTreeSet<usize> = nodes[node_index]
            .writes()
            .iter()
            .map(|resource| resource.index())
            .collect();
        for resource in unique_writes {
            writers[resource].push(node_index);
        }
    }

    for (resource_index, resource) in resources.iter().enumerate() {
        if !resource.is_transient() {
            continue;
        }
        if writers[resource_index].len() > 1 {
            let writer_names: Vec<String> = writers[resource_index]
                .iter()
                .map(|&index| nodes[index].name().to_string())
                .collect();
            return Err(GraphError::DuplicateWriter {
                resource: resource.name().to_string(),
                writers: writer_names,
            });
        }
    }

    for &node_index in &enabled {
        for resource in nodes[node_index].reads() {
            let desc = &resources[resource.index()];
            if desc.is_transient() && writers[resource.index()].is_empty() {
                return Err(GraphError::MissingWriter {
                    resource: desc.name().to_string(),
                    reader: nodes[node_index].name().to_string(),
                });
            }
        }
    }

    // Ребро from -> to: from обязан выполниться раньше to.
    let mut edges: Vec<BTreeSet<usize>> = vec![BTreeSet::new(); nodes.len()];

    // Transient: единственный писатель предшествует каждому читателю.
    for (resource_index, resource) in resources.iter().enumerate() {
        if !resource.is_transient() {
            continue;
        }
        let Some(&writer) = writers[resource_index].first() else {
            continue;
        };
        for &node_index in &enabled {
            let reads = nodes[node_index]
                .reads()
                .iter()
                .any(|candidate| candidate.index() == resource_index);
            if reads && node_index != writer {
                edges[writer].insert(node_index);
            }
        }
    }

    // External: одна версия на кадр, все использования идут в порядке
    // объявления. Это фиксирует текущий порядок проходов (sky → scene →
    // clouds → ships → overlay) и не даёт переставить load/store.
    for (resource_index, resource) in resources.iter().enumerate() {
        if resource.is_transient() {
            continue;
        }
        let uses: Vec<usize> = enabled
            .iter()
            .copied()
            .filter(|&node_index| {
                nodes[node_index]
                    .reads()
                    .iter()
                    .chain(nodes[node_index].writes().iter())
                    .any(|resource| resource.index() == resource_index)
            })
            .collect();
        for pair in uses.windows(2) {
            edges[pair[0]].insert(pair[1]);
        }
    }

    // Явные зависимости. Ссылка на выключенный узел игнорируется: узел не
    // выполняется, и требовать его в плане нельзя.
    for &node_index in &enabled {
        for dependency in nodes[node_index].dependencies() {
            if !nodes[dependency.index()].is_enabled() {
                continue;
            }
            edges[dependency.index()].insert(node_index);
        }
    }

    let mut indegree = vec![0usize; nodes.len()];
    for outgoing in &edges {
        for &target in outgoing {
            indegree[target] += 1;
        }
    }

    let mut ready: BTreeSet<usize> = enabled
        .iter()
        .copied()
        .filter(|&node_index| indegree[node_index] == 0)
        .collect();
    let mut order = Vec::with_capacity(enabled.len());
    while let Some(node_index) = ready.pop_first() {
        order.push(node_index);
        for &target in &edges[node_index] {
            indegree[target] -= 1;
            if indegree[target] == 0 {
                ready.insert(target);
            }
        }
    }

    if order.len() != enabled.len() {
        let cycle_nodes = enabled
            .iter()
            .filter(|&&node_index| indegree[node_index] > 0)
            .map(|&node_index| nodes[node_index].name().to_string())
            .collect();
        return Err(GraphError::Cycle { nodes: cycle_nodes });
    }

    let mut first_use = vec![usize::MAX; resources.len()];
    let mut last_use = vec![0usize; resources.len()];
    for (position, &node_index) in order.iter().enumerate() {
        let used: BTreeSet<usize> = nodes[node_index]
            .reads()
            .iter()
            .chain(nodes[node_index].writes().iter())
            .map(|resource| resource.index())
            .collect();
        for resource_index in used {
            first_use[resource_index] = first_use[resource_index].min(position);
            last_use[resource_index] = last_use[resource_index].max(position);
        }
    }

    let lifetimes: Vec<Option<ResourceLifetimeSpan>> = first_use
        .iter()
        .zip(last_use.iter())
        .map(|(&first, &last)| {
            if first == usize::MAX {
                None
            } else {
                Some(ResourceLifetimeSpan {
                    first_use: first,
                    last_use: last,
                })
            }
        })
        .collect();

    let planned_nodes = order
        .iter()
        .map(|&node_index| {
            let node = &nodes[node_index];
            PlannedNode {
                id: NodeId(node_index),
                name: node.name().to_string(),
                pass_index: node.pass_index(),
                reads: node.reads().to_vec(),
                writes: node.writes().to_vec(),
            }
        })
        .collect();

    Ok(ValidatedGraph {
        nodes: planned_nodes,
        lifetimes,
    })
}

#[cfg(test)]
mod tests {
    use super::*;

    fn texture(name: &str) -> ResourceDesc {
        ResourceDesc::transient_texture(name, TextureFormat::Rgba8Unorm, 640, 360)
    }

    fn names(plan: &RenderGraphPlan) -> Vec<&str> {
        plan.ordered_names().collect()
    }

    #[test]
    fn linear_chain_is_sorted_by_resource_dependencies() {
        let mut builder = RenderGraphBuilder::new();
        let a = builder.add_resource(texture("a")).unwrap();
        let b = builder.add_resource(texture("b")).unwrap();
        let c = builder.add_resource(texture("c")).unwrap();

        // Объявляем в обратном порядке: граф обязан опереться на ресурсы,
        // а не на порядок вызовов.
        builder
            .add_node(RenderNode::new("third", 2).read(b).write(c))
            .unwrap();
        builder
            .add_node(RenderNode::new("first", 0).write(a))
            .unwrap();
        builder
            .add_node(RenderNode::new("second", 1).read(a).write(b))
            .unwrap();

        let plan = builder.build().unwrap();
        assert_eq!(vec!["first", "second", "third"], names(&plan));
        assert_eq!(vec![0, 1, 2], plan.pass_indices());
        assert_eq!(Ok(()), plan.validate());
    }

    #[test]
    fn diamond_runs_root_then_branches_then_merge() {
        let mut builder = RenderGraphBuilder::new();
        let root = builder.add_resource(texture("root")).unwrap();
        let left = builder.add_resource(texture("left")).unwrap();
        let right = builder.add_resource(texture("right")).unwrap();
        let merged = builder.add_resource(texture("merged")).unwrap();

        // Вставка merge/left/right/root: топопорядок не должен следовать ей.
        builder
            .add_node(
                RenderNode::new("merge", 3)
                    .read(left)
                    .read(right)
                    .write(merged),
            )
            .unwrap();
        builder
            .add_node(RenderNode::new("left", 1).read(root).write(left))
            .unwrap();
        builder
            .add_node(RenderNode::new("right", 2).read(root).write(right))
            .unwrap();
        builder
            .add_node(RenderNode::new("root", 0).write(root))
            .unwrap();

        let plan = builder.build().unwrap();
        assert_eq!(vec!["root", "left", "right", "merge"], names(&plan));
        assert_eq!(vec![0, 1, 2, 3], plan.pass_indices());
    }

    #[test]
    fn cycle_is_reported_with_involved_nodes() {
        let mut builder = RenderGraphBuilder::new();
        let x = builder.add_resource(texture("x")).unwrap();
        let y = builder.add_resource(texture("y")).unwrap();
        builder
            .add_node(RenderNode::new("a", 0).write(x).read(y))
            .unwrap();
        builder
            .add_node(RenderNode::new("b", 1).read(x).write(y))
            .unwrap();

        match builder.build() {
            Err(GraphError::Cycle { nodes }) => {
                assert_eq!(vec!["a", "b"], nodes);
            }
            other => panic!("expected cycle, got {other:?}"),
        }
    }

    #[test]
    fn duplicate_transient_writer_is_rejected() {
        let mut builder = RenderGraphBuilder::new();
        let target = builder.add_resource(texture("target")).unwrap();
        builder
            .add_node(RenderNode::new("first", 0).write(target))
            .unwrap();
        builder
            .add_node(RenderNode::new("second", 1).write(target))
            .unwrap();

        match builder.build() {
            Err(GraphError::DuplicateWriter { resource, writers }) => {
                assert_eq!("target", resource);
                assert_eq!(vec!["first", "second"], writers);
            }
            other => panic!("expected duplicate writer, got {other:?}"),
        }
    }

    #[test]
    fn duplicate_names_are_rejected_at_insertion() {
        let mut builder = RenderGraphBuilder::new();
        builder.add_resource(texture("color")).unwrap();
        assert_eq!(
            Err(GraphError::DuplicateResourceName("color".to_string())),
            builder.add_resource(texture("color"))
        );

        builder.add_node(RenderNode::new("sky", 0)).unwrap();
        assert_eq!(
            Err(GraphError::DuplicateNodeName("sky".to_string())),
            builder.add_node(RenderNode::new("sky", 1))
        );
    }

    #[test]
    fn missing_resource_reference_is_rejected() {
        let mut builder = RenderGraphBuilder::new();
        builder.add_resource(texture("known")).unwrap();
        builder
            .add_node(RenderNode::new("broken", 0).read(ResourceId(7)))
            .unwrap();

        assert_eq!(
            Err(GraphError::UnknownResource {
                node: "broken".to_string(),
                resource: ResourceId(7),
            }),
            builder.build()
        );
    }

    #[test]
    fn transient_without_a_writer_is_rejected_when_read() {
        let mut builder = RenderGraphBuilder::new();
        let orphan = builder.add_resource(texture("orphan")).unwrap();
        builder
            .add_node(RenderNode::new("reader", 0).read(orphan))
            .unwrap();

        match builder.build() {
            Err(GraphError::MissingWriter { resource, reader }) => {
                assert_eq!("orphan", resource);
                assert_eq!("reader", reader);
            }
            other => panic!("expected missing writer, got {other:?}"),
        }
    }

    #[test]
    fn disabled_node_is_excluded_from_order_and_validation() {
        let mut builder = RenderGraphBuilder::new();
        let only_disabled = builder.add_resource(texture("debug-only")).unwrap();
        builder.add_node(RenderNode::new("sky", 0)).unwrap();
        builder
            .add_node(RenderNode::new("debug", 1).write(only_disabled).disabled())
            .unwrap();
        builder.add_node(RenderNode::new("overlay", 2)).unwrap();

        let plan = builder.build().unwrap();
        assert_eq!(vec!["sky", "overlay"], names(&plan));
        assert!(plan.node_by_name("debug").is_none());
        // Ресурс выключенного узла остаётся объявленным, но не используется.
        assert_eq!(None, plan.lifetime(only_disabled));
    }

    #[test]
    fn independent_nodes_keep_insertion_order() {
        let mut builder = RenderGraphBuilder::new();
        for (index, name) in ["alpha", "beta", "gamma"].iter().enumerate() {
            builder.add_node(RenderNode::new(*name, index)).unwrap();
        }

        let plan = builder.build().unwrap();
        assert_eq!(vec!["alpha", "beta", "gamma"], names(&plan));
    }

    #[test]
    fn explicit_dependency_cycle_is_reported() {
        let mut builder = RenderGraphBuilder::new();
        let first = builder
            .add_node(RenderNode::new("first", 0).after(NodeId(1)))
            .unwrap();
        builder
            .add_node(RenderNode::new("second", 1).after(first))
            .unwrap();

        match builder.build() {
            Err(GraphError::Cycle { nodes }) => assert_eq!(vec!["first", "second"], nodes),
            other => panic!("expected cycle, got {other:?}"),
        }
    }

    #[test]
    fn explicit_dependency_reorders_normally_independent_nodes() {
        let mut builder = RenderGraphBuilder::new();
        let first = builder.add_node(RenderNode::new("first", 0)).unwrap();
        builder
            .add_node(RenderNode::new("second", 1).after(first))
            .unwrap();

        let plan = builder.build().unwrap();
        assert_eq!(vec!["first", "second"], names(&plan));
    }

    #[test]
    fn resource_lifetimes_enable_disjoint_aliasing() {
        let mut builder = RenderGraphBuilder::new();
        let first = builder.add_resource(texture("first")).unwrap();
        let second = builder.add_resource(texture("second")).unwrap();
        let third = builder.add_resource(texture("third")).unwrap();
        let frame = builder
            .add_resource(ResourceDesc::external_texture(
                "frame-color",
                TextureFormat::Rgba8UnormSrgb,
                TextureExtent::Target,
            ))
            .unwrap();

        builder
            .add_node(RenderNode::new("a", 0).write(first).write(frame))
            .unwrap();
        builder
            .add_node(RenderNode::new("b", 1).read(first).write(second))
            .unwrap();
        builder
            .add_node(RenderNode::new("c", 2).read(second).write(third))
            .unwrap();
        builder
            .add_node(RenderNode::new("d", 3).read(third).read(frame))
            .unwrap();

        let plan = builder.build().unwrap();
        assert_eq!(
            Some(ResourceLifetimeSpan {
                first_use: 0,
                last_use: 1
            }),
            plan.lifetime(first)
        );
        assert_eq!(
            Some(ResourceLifetimeSpan {
                first_use: 1,
                last_use: 2
            }),
            plan.lifetime(second)
        );
        assert_eq!(
            Some(ResourceLifetimeSpan {
                first_use: 2,
                last_use: 3
            }),
            plan.lifetime(third)
        );

        assert!(plan.can_alias(first, third));
        assert!(!plan.can_alias(first, second));
        assert!(!plan.can_alias(second, third));
        // External-ресурс не участвует в алиасинге, даже если интервалы
        // формально не пересекаются.
        assert!(!plan.can_alias(first, frame));
    }

    #[test]
    fn aliasing_requires_the_same_resource_class() {
        let mut builder = RenderGraphBuilder::new();
        let tex = builder.add_resource(texture("tex")).unwrap();
        let buf = builder
            .add_resource(ResourceDesc::transient_buffer("buf", 1024))
            .unwrap();
        builder
            .add_node(RenderNode::new("a", 0).write(tex))
            .unwrap();
        builder
            .add_node(RenderNode::new("b", 1).write(buf))
            .unwrap();

        let plan = builder.build().unwrap();
        // Интервалы не пересекаются, но текстура не может лечь в буфер.
        assert!(!plan.can_alias(tex, buf));
        assert!(!plan.can_alias(tex, tex));
    }

    #[test]
    fn transient_resources_are_exposed_in_declaration_order() {
        let mut builder = RenderGraphBuilder::new();
        builder.add_resource(texture("color")).unwrap();
        builder
            .add_resource(ResourceDesc::external_texture(
                "frame",
                TextureFormat::Rgba8UnormSrgb,
                TextureExtent::Target,
            ))
            .unwrap();
        builder
            .add_resource(ResourceDesc::transient_buffer("uniforms", 256))
            .unwrap();

        let plan = builder.build().unwrap();
        let names: Vec<&str> = plan
            .transient_resources()
            .map(|(_, resource)| resource.name())
            .collect();
        assert_eq!(vec!["color", "uniforms"], names);
        assert_eq!(3, plan.resources().len());
    }

    #[test]
    fn external_resource_allows_multiple_ordered_writers() {
        let mut builder = RenderGraphBuilder::new();
        let color = builder
            .add_resource(ResourceDesc::external_texture(
                "frame-color",
                TextureFormat::Rgba8UnormSrgb,
                TextureExtent::Target,
            ))
            .unwrap();
        let depth = builder
            .add_resource(ResourceDesc::external_texture(
                "depth",
                TextureFormat::Depth32Float,
                TextureExtent::Target,
            ))
            .unwrap();

        for (index, name) in ["sky", "scene", "clouds", "ships", "overlay"]
            .iter()
            .enumerate()
        {
            let mut node = RenderNode::new(*name, index).write(color);
            if index == 1 {
                node = node.write(depth);
            }
            if index > 1 && index < 4 {
                node = node.read(depth);
            }
            builder.add_node(node).unwrap();
        }

        let plan = builder.build().unwrap();
        assert_eq!(
            vec!["sky", "scene", "clouds", "ships", "overlay"],
            names(&plan)
        );
        assert_eq!(Ok(()), plan.validate());
    }

    #[test]
    fn invalid_resources_are_rejected() {
        let mut builder = RenderGraphBuilder::new();
        assert_eq!(
            Err(GraphError::InvalidResource {
                resource: "zero".to_string(),
                reason: "texture extent has a zero dimension".to_string(),
            }),
            builder.add_resource(ResourceDesc::transient_texture(
                "zero",
                TextureFormat::Rgba8Unorm,
                0,
                10
            ))
        );
        assert_eq!(
            Err(GraphError::InvalidResource {
                resource: "empty".to_string(),
                reason: "buffer size is zero".to_string(),
            }),
            builder.add_resource(ResourceDesc::transient_buffer("empty", 0))
        );
        assert_eq!(
            Err(GraphError::InvalidResource {
                resource: "swapchain".to_string(),
                reason: "transient texture must have a fixed extent, not the frame target"
                    .to_string(),
            }),
            builder.add_resource(ResourceDesc {
                name: "swapchain".to_string(),
                kind: ResourceKind::Texture {
                    format: TextureFormat::Rgba8UnormSrgb,
                    extent: TextureExtent::Target,
                },
                lifetime: ResourceLifetime::Transient,
            })
        );
    }
}
