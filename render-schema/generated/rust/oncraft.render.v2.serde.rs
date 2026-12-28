impl serde::Serialize for CommandAck {
    #[allow(deprecated)]
    fn serialize<S>(&self, serializer: S) -> std::result::Result<S::Ok, S::Error>
    where
        S: serde::Serializer,
    {
        use serde::ser::SerializeStruct;
        let mut len = 0;
        if self.schema_version != 0 {
            len += 1;
        }
        if !self.command_id.is_empty() {
            len += 1;
        }
        if self.accepted {
            len += 1;
        }
        if self.code.is_some() {
            len += 1;
        }
        if self.message.is_some() {
            len += 1;
        }
        if self.r#type.is_some() {
            len += 1;
        }
        let mut struct_ser = serializer.serialize_struct("oncraft.render.v2.CommandAck", len)?;
        if self.schema_version != 0 {
            struct_ser.serialize_field("schemaVersion", &self.schema_version)?;
        }
        if !self.command_id.is_empty() {
            struct_ser.serialize_field("commandId", &self.command_id)?;
        }
        if self.accepted {
            struct_ser.serialize_field("accepted", &self.accepted)?;
        }
        if let Some(v) = self.code.as_ref() {
            struct_ser.serialize_field("code", v)?;
        }
        if let Some(v) = self.message.as_ref() {
            struct_ser.serialize_field("message", v)?;
        }
        if let Some(v) = self.r#type.as_ref() {
            let v = RenderMessageType::try_from(*v)
                .map_err(|_| serde::ser::Error::custom(format!("Invalid variant {}", *v)))?;
            struct_ser.serialize_field("type", &v)?;
        }
        struct_ser.end()
    }
}
impl<'de> serde::Deserialize<'de> for CommandAck {
    #[allow(deprecated)]
    fn deserialize<D>(deserializer: D) -> std::result::Result<Self, D::Error>
    where
        D: serde::Deserializer<'de>,
    {
        const FIELDS: &[&str] = &[
            "schema_version",
            "schemaVersion",
            "command_id",
            "commandId",
            "accepted",
            "code",
            "message",
            "type",
        ];

        #[allow(clippy::enum_variant_names)]
        enum GeneratedField {
            SchemaVersion,
            CommandId,
            Accepted,
            Code,
            Message,
            Type,
            __SkipField__,
        }
        impl<'de> serde::Deserialize<'de> for GeneratedField {
            fn deserialize<D>(deserializer: D) -> std::result::Result<GeneratedField, D::Error>
            where
                D: serde::Deserializer<'de>,
            {
                struct GeneratedVisitor;

                impl serde::de::Visitor<'_> for GeneratedVisitor {
                    type Value = GeneratedField;

                    fn expecting(&self, formatter: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
                        write!(formatter, "expected one of: {:?}", &FIELDS)
                    }

                    #[allow(unused_variables)]
                    fn visit_str<E>(self, value: &str) -> std::result::Result<GeneratedField, E>
                    where
                        E: serde::de::Error,
                    {
                        match value {
                            "schemaVersion" | "schema_version" => Ok(GeneratedField::SchemaVersion),
                            "commandId" | "command_id" => Ok(GeneratedField::CommandId),
                            "accepted" => Ok(GeneratedField::Accepted),
                            "code" => Ok(GeneratedField::Code),
                            "message" => Ok(GeneratedField::Message),
                            "type" => Ok(GeneratedField::Type),
                            _ => Ok(GeneratedField::__SkipField__),
                        }
                    }
                }
                deserializer.deserialize_identifier(GeneratedVisitor)
            }
        }
        struct GeneratedVisitor;
        impl<'de> serde::de::Visitor<'de> for GeneratedVisitor {
            type Value = CommandAck;

            fn expecting(&self, formatter: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
                formatter.write_str("struct oncraft.render.v2.CommandAck")
            }

            fn visit_map<V>(self, mut map_: V) -> std::result::Result<CommandAck, V::Error>
                where
                    V: serde::de::MapAccess<'de>,
            {
                let mut schema_version__ = None;
                let mut command_id__ = None;
                let mut accepted__ = None;
                let mut code__ = None;
                let mut message__ = None;
                let mut r#type__ = None;
                while let Some(k) = map_.next_key()? {
                    match k {
                        GeneratedField::SchemaVersion => {
                            if schema_version__.is_some() {
                                return Err(serde::de::Error::duplicate_field("schemaVersion"));
                            }
                            schema_version__ = 
                                Some(map_.next_value::<::pbjson::private::NumberDeserialize<_>>()?.0)
                            ;
                        }
                        GeneratedField::CommandId => {
                            if command_id__.is_some() {
                                return Err(serde::de::Error::duplicate_field("commandId"));
                            }
                            command_id__ = Some(map_.next_value()?);
                        }
                        GeneratedField::Accepted => {
                            if accepted__.is_some() {
                                return Err(serde::de::Error::duplicate_field("accepted"));
                            }
                            accepted__ = Some(map_.next_value()?);
                        }
                        GeneratedField::Code => {
                            if code__.is_some() {
                                return Err(serde::de::Error::duplicate_field("code"));
                            }
                            code__ = map_.next_value()?;
                        }
                        GeneratedField::Message => {
                            if message__.is_some() {
                                return Err(serde::de::Error::duplicate_field("message"));
                            }
                            message__ = map_.next_value()?;
                        }
                        GeneratedField::Type => {
                            if r#type__.is_some() {
                                return Err(serde::de::Error::duplicate_field("type"));
                            }
                            r#type__ = map_.next_value::<::std::option::Option<RenderMessageType>>()?.map(|x| x as i32);
                        }
                        GeneratedField::__SkipField__ => {
                            let _ = map_.next_value::<serde::de::IgnoredAny>()?;
                        }
                    }
                }
                Ok(CommandAck {
                    schema_version: schema_version__.unwrap_or_default(),
                    command_id: command_id__.unwrap_or_default(),
                    accepted: accepted__.unwrap_or_default(),
                    code: code__,
                    message: message__,
                    r#type: r#type__,
                })
            }
        }
        deserializer.deserialize_struct("oncraft.render.v2.CommandAck", FIELDS, GeneratedVisitor)
    }
}
impl serde::Serialize for RenderActivityStatus {
    #[allow(deprecated)]
    fn serialize<S>(&self, serializer: S) -> std::result::Result<S::Ok, S::Error>
    where
        S: serde::Serializer,
    {
        let variant = match self {
            Self::Available => "AVAILABLE",
            Self::Active => "ACTIVE",
            Self::ReadyToTurnIn => "READY_TO_TURN_IN",
        };
        serializer.serialize_str(variant)
    }
}
impl<'de> serde::Deserialize<'de> for RenderActivityStatus {
    #[allow(deprecated)]
    fn deserialize<D>(deserializer: D) -> std::result::Result<Self, D::Error>
    where
        D: serde::Deserializer<'de>,
    {
        const FIELDS: &[&str] = &[
            "AVAILABLE",
            "ACTIVE",
            "READY_TO_TURN_IN",
        ];

        struct GeneratedVisitor;

        impl serde::de::Visitor<'_> for GeneratedVisitor {
            type Value = RenderActivityStatus;

            fn expecting(&self, formatter: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
                write!(formatter, "expected one of: {:?}", &FIELDS)
            }

            fn visit_i64<E>(self, v: i64) -> std::result::Result<Self::Value, E>
            where
                E: serde::de::Error,
            {
                i32::try_from(v)
                    .ok()
                    .and_then(|x| x.try_into().ok())
                    .ok_or_else(|| {
                        serde::de::Error::invalid_value(serde::de::Unexpected::Signed(v), &self)
                    })
            }

            fn visit_u64<E>(self, v: u64) -> std::result::Result<Self::Value, E>
            where
                E: serde::de::Error,
            {
                i32::try_from(v)
                    .ok()
                    .and_then(|x| x.try_into().ok())
                    .ok_or_else(|| {
                        serde::de::Error::invalid_value(serde::de::Unexpected::Unsigned(v), &self)
                    })
            }

            fn visit_str<E>(self, value: &str) -> std::result::Result<Self::Value, E>
            where
                E: serde::de::Error,
            {
                match value {
                    "AVAILABLE" => Ok(RenderActivityStatus::Available),
                    "ACTIVE" => Ok(RenderActivityStatus::Active),
                    "READY_TO_TURN_IN" => Ok(RenderActivityStatus::ReadyToTurnIn),
                    _ => Err(serde::de::Error::unknown_variant(value, FIELDS)),
                }
            }
        }
        deserializer.deserialize_any(GeneratedVisitor)
    }
}
impl serde::Serialize for RenderActivitySummary {
    #[allow(deprecated)]
    fn serialize<S>(&self, serializer: S) -> std::result::Result<S::Ok, S::Error>
    where
        S: serde::Serializer,
    {
        use serde::ser::SerializeStruct;
        let mut len = 0;
        if !self.activity_id.is_empty() {
            len += 1;
        }
        if !self.title.is_empty() {
            len += 1;
        }
        if !self.body.is_empty() {
            len += 1;
        }
        if self.objective.is_some() {
            len += 1;
        }
        if self.status != 0 {
            len += 1;
        }
        if self.ready_to_turn_in {
            len += 1;
        }
        if self.can_accept {
            len += 1;
        }
        if self.can_turn_in {
            len += 1;
        }
        if self.current_step_id.is_some() {
            len += 1;
        }
        if self.progress != 0 {
            len += 1;
        }
        if self.image_id.is_some() {
            len += 1;
        }
        if !self.choices.is_empty() {
            len += 1;
        }
        if self.reward.is_some() {
            len += 1;
        }
        if self.rich_title.is_some() {
            len += 1;
        }
        if self.rich_body.is_some() {
            len += 1;
        }
        if self.rich_objective.is_some() {
            len += 1;
        }
        let mut struct_ser = serializer.serialize_struct("oncraft.render.v2.RenderActivitySummary", len)?;
        if !self.activity_id.is_empty() {
            struct_ser.serialize_field("activityId", &self.activity_id)?;
        }
        if !self.title.is_empty() {
            struct_ser.serialize_field("title", &self.title)?;
        }
        if !self.body.is_empty() {
            struct_ser.serialize_field("body", &self.body)?;
        }
        if let Some(v) = self.objective.as_ref() {
            struct_ser.serialize_field("objective", v)?;
        }
        if self.status != 0 {
            let v = RenderActivityStatus::try_from(self.status)
                .map_err(|_| serde::ser::Error::custom(format!("Invalid variant {}", self.status)))?;
            struct_ser.serialize_field("status", &v)?;
        }
        if self.ready_to_turn_in {
            struct_ser.serialize_field("readyToTurnIn", &self.ready_to_turn_in)?;
        }
        if self.can_accept {
            struct_ser.serialize_field("canAccept", &self.can_accept)?;
        }
        if self.can_turn_in {
            struct_ser.serialize_field("canTurnIn", &self.can_turn_in)?;
        }
        if let Some(v) = self.current_step_id.as_ref() {
            struct_ser.serialize_field("currentStepId", v)?;
        }
        if self.progress != 0 {
            struct_ser.serialize_field("progress", &self.progress)?;
        }
        if let Some(v) = self.image_id.as_ref() {
            struct_ser.serialize_field("imageId", v)?;
        }
        if !self.choices.is_empty() {
            struct_ser.serialize_field("choices", &self.choices)?;
        }
        if let Some(v) = self.reward.as_ref() {
            struct_ser.serialize_field("reward", v)?;
        }
        if let Some(v) = self.rich_title.as_ref() {
            struct_ser.serialize_field("richTitle", v)?;
        }
        if let Some(v) = self.rich_body.as_ref() {
            struct_ser.serialize_field("richBody", v)?;
        }
        if let Some(v) = self.rich_objective.as_ref() {
            struct_ser.serialize_field("richObjective", v)?;
        }
        struct_ser.end()
    }
}
impl<'de> serde::Deserialize<'de> for RenderActivitySummary {
    #[allow(deprecated)]
    fn deserialize<D>(deserializer: D) -> std::result::Result<Self, D::Error>
    where
        D: serde::Deserializer<'de>,
    {
        const FIELDS: &[&str] = &[
            "activity_id",
            "activityId",
            "title",
            "body",
            "objective",
            "status",
            "ready_to_turn_in",
            "readyToTurnIn",
            "can_accept",
            "canAccept",
            "can_turn_in",
            "canTurnIn",
            "current_step_id",
            "currentStepId",
            "progress",
            "image_id",
            "imageId",
            "choices",
            "reward",
            "rich_title",
            "richTitle",
            "rich_body",
            "richBody",
            "rich_objective",
            "richObjective",
        ];

        #[allow(clippy::enum_variant_names)]
        enum GeneratedField {
            ActivityId,
            Title,
            Body,
            Objective,
            Status,
            ReadyToTurnIn,
            CanAccept,
            CanTurnIn,
            CurrentStepId,
            Progress,
            ImageId,
            Choices,
            Reward,
            RichTitle,
            RichBody,
            RichObjective,
            __SkipField__,
        }
        impl<'de> serde::Deserialize<'de> for GeneratedField {
            fn deserialize<D>(deserializer: D) -> std::result::Result<GeneratedField, D::Error>
            where
                D: serde::Deserializer<'de>,
            {
                struct GeneratedVisitor;

                impl serde::de::Visitor<'_> for GeneratedVisitor {
                    type Value = GeneratedField;

                    fn expecting(&self, formatter: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
                        write!(formatter, "expected one of: {:?}", &FIELDS)
                    }

                    #[allow(unused_variables)]
                    fn visit_str<E>(self, value: &str) -> std::result::Result<GeneratedField, E>
                    where
                        E: serde::de::Error,
                    {
                        match value {
                            "activityId" | "activity_id" => Ok(GeneratedField::ActivityId),
                            "title" => Ok(GeneratedField::Title),
                            "body" => Ok(GeneratedField::Body),
                            "objective" => Ok(GeneratedField::Objective),
                            "status" => Ok(GeneratedField::Status),
                            "readyToTurnIn" | "ready_to_turn_in" => Ok(GeneratedField::ReadyToTurnIn),
                            "canAccept" | "can_accept" => Ok(GeneratedField::CanAccept),
                            "canTurnIn" | "can_turn_in" => Ok(GeneratedField::CanTurnIn),
                            "currentStepId" | "current_step_id" => Ok(GeneratedField::CurrentStepId),
                            "progress" => Ok(GeneratedField::Progress),
                            "imageId" | "image_id" => Ok(GeneratedField::ImageId),
                            "choices" => Ok(GeneratedField::Choices),
                            "reward" => Ok(GeneratedField::Reward),
                            "richTitle" | "rich_title" => Ok(GeneratedField::RichTitle),
                            "richBody" | "rich_body" => Ok(GeneratedField::RichBody),
                            "richObjective" | "rich_objective" => Ok(GeneratedField::RichObjective),
                            _ => Ok(GeneratedField::__SkipField__),
                        }
                    }
                }
                deserializer.deserialize_identifier(GeneratedVisitor)
            }
        }
        struct GeneratedVisitor;
        impl<'de> serde::de::Visitor<'de> for GeneratedVisitor {
            type Value = RenderActivitySummary;

            fn expecting(&self, formatter: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
                formatter.write_str("struct oncraft.render.v2.RenderActivitySummary")
            }

            fn visit_map<V>(self, mut map_: V) -> std::result::Result<RenderActivitySummary, V::Error>
                where
                    V: serde::de::MapAccess<'de>,
            {
                let mut activity_id__ = None;
                let mut title__ = None;
                let mut body__ = None;
                let mut objective__ = None;
                let mut status__ = None;
                let mut ready_to_turn_in__ = None;
                let mut can_accept__ = None;
                let mut can_turn_in__ = None;
                let mut current_step_id__ = None;
                let mut progress__ = None;
                let mut image_id__ = None;
                let mut choices__ = None;
                let mut reward__ = None;
                let mut rich_title__ = None;
                let mut rich_body__ = None;
                let mut rich_objective__ = None;
                while let Some(k) = map_.next_key()? {
                    match k {
                        GeneratedField::ActivityId => {
                            if activity_id__.is_some() {
                                return Err(serde::de::Error::duplicate_field("activityId"));
                            }
                            activity_id__ = Some(map_.next_value()?);
                        }
                        GeneratedField::Title => {
                            if title__.is_some() {
                                return Err(serde::de::Error::duplicate_field("title"));
                            }
                            title__ = Some(map_.next_value()?);
                        }
                        GeneratedField::Body => {
                            if body__.is_some() {
                                return Err(serde::de::Error::duplicate_field("body"));
                            }
                            body__ = Some(map_.next_value()?);
                        }
                        GeneratedField::Objective => {
                            if objective__.is_some() {
                                return Err(serde::de::Error::duplicate_field("objective"));
                            }
                            objective__ = map_.next_value()?;
                        }
                        GeneratedField::Status => {
                            if status__.is_some() {
                                return Err(serde::de::Error::duplicate_field("status"));
                            }
                            status__ = Some(map_.next_value::<RenderActivityStatus>()? as i32);
                        }
                        GeneratedField::ReadyToTurnIn => {
                            if ready_to_turn_in__.is_some() {
                                return Err(serde::de::Error::duplicate_field("readyToTurnIn"));
                            }
                            ready_to_turn_in__ = Some(map_.next_value()?);
                        }
                        GeneratedField::CanAccept => {
                            if can_accept__.is_some() {
                                return Err(serde::de::Error::duplicate_field("canAccept"));
                            }
                            can_accept__ = Some(map_.next_value()?);
                        }
                        GeneratedField::CanTurnIn => {
                            if can_turn_in__.is_some() {
                                return Err(serde::de::Error::duplicate_field("canTurnIn"));
                            }
                            can_turn_in__ = Some(map_.next_value()?);
                        }
                        GeneratedField::CurrentStepId => {
                            if current_step_id__.is_some() {
                                return Err(serde::de::Error::duplicate_field("currentStepId"));
                            }
                            current_step_id__ = map_.next_value()?;
                        }
                        GeneratedField::Progress => {
                            if progress__.is_some() {
                                return Err(serde::de::Error::duplicate_field("progress"));
                            }
                            progress__ = 
                                Some(map_.next_value::<::pbjson::private::NumberDeserialize<_>>()?.0)
                            ;
                        }
                        GeneratedField::ImageId => {
                            if image_id__.is_some() {
                                return Err(serde::de::Error::duplicate_field("imageId"));
                            }
                            image_id__ = map_.next_value()?;
                        }
                        GeneratedField::Choices => {
                            if choices__.is_some() {
                                return Err(serde::de::Error::duplicate_field("choices"));
                            }
                            choices__ = Some(map_.next_value()?);
                        }
                        GeneratedField::Reward => {
                            if reward__.is_some() {
                                return Err(serde::de::Error::duplicate_field("reward"));
                            }
                            reward__ = map_.next_value()?;
                        }
                        GeneratedField::RichTitle => {
                            if rich_title__.is_some() {
                                return Err(serde::de::Error::duplicate_field("richTitle"));
                            }
                            rich_title__ = map_.next_value()?;
                        }
                        GeneratedField::RichBody => {
                            if rich_body__.is_some() {
                                return Err(serde::de::Error::duplicate_field("richBody"));
                            }
                            rich_body__ = map_.next_value()?;
                        }
                        GeneratedField::RichObjective => {
                            if rich_objective__.is_some() {
                                return Err(serde::de::Error::duplicate_field("richObjective"));
                            }
                            rich_objective__ = map_.next_value()?;
                        }
                        GeneratedField::__SkipField__ => {
                            let _ = map_.next_value::<serde::de::IgnoredAny>()?;
                        }
                    }
                }
                Ok(RenderActivitySummary {
                    activity_id: activity_id__.unwrap_or_default(),
                    title: title__.unwrap_or_default(),
                    body: body__.unwrap_or_default(),
                    objective: objective__,
                    status: status__.unwrap_or_default(),
                    ready_to_turn_in: ready_to_turn_in__.unwrap_or_default(),
                    can_accept: can_accept__.unwrap_or_default(),
                    can_turn_in: can_turn_in__.unwrap_or_default(),
                    current_step_id: current_step_id__,
                    progress: progress__.unwrap_or_default(),
                    image_id: image_id__,
                    choices: choices__.unwrap_or_default(),
                    reward: reward__,
                    rich_title: rich_title__,
                    rich_body: rich_body__,
                    rich_objective: rich_objective__,
                })
            }
        }
        deserializer.deserialize_struct("oncraft.render.v2.RenderActivitySummary", FIELDS, GeneratedVisitor)
    }
}
impl serde::Serialize for RenderBody {
    #[allow(deprecated)]
    fn serialize<S>(&self, serializer: S) -> std::result::Result<S::Ok, S::Error>
    where
        S: serde::Serializer,
    {
        use serde::ser::SerializeStruct;
        let mut len = 0;
        if !self.id.is_empty() {
            len += 1;
        }
        if self.kind != 0 {
            len += 1;
        }
        if self.position.is_some() {
            len += 1;
        }
        if self.radius != 0. {
            len += 1;
        }
        if !self.model_id.is_empty() {
            len += 1;
        }
        if self.orbit_radius.is_some() {
            len += 1;
        }
        if self.orbit_parent_id.is_some() {
            len += 1;
        }
        if self.orbit_center.is_some() {
            len += 1;
        }
        let mut struct_ser = serializer.serialize_struct("oncraft.render.v2.RenderBody", len)?;
        if !self.id.is_empty() {
            struct_ser.serialize_field("id", &self.id)?;
        }
        if self.kind != 0 {
            let v = render_body::Kind::try_from(self.kind)
                .map_err(|_| serde::ser::Error::custom(format!("Invalid variant {}", self.kind)))?;
            struct_ser.serialize_field("kind", &v)?;
        }
        if let Some(v) = self.position.as_ref() {
            struct_ser.serialize_field("position", v)?;
        }
        if self.radius != 0. {
            struct_ser.serialize_field("radius", &self.radius)?;
        }
        if !self.model_id.is_empty() {
            struct_ser.serialize_field("modelId", &self.model_id)?;
        }
        if let Some(v) = self.orbit_radius.as_ref() {
            struct_ser.serialize_field("orbitRadius", v)?;
        }
        if let Some(v) = self.orbit_parent_id.as_ref() {
            struct_ser.serialize_field("orbitParentId", v)?;
        }
        if let Some(v) = self.orbit_center.as_ref() {
            struct_ser.serialize_field("orbitCenter", v)?;
        }
        struct_ser.end()
    }
}
impl<'de> serde::Deserialize<'de> for RenderBody {
    #[allow(deprecated)]
    fn deserialize<D>(deserializer: D) -> std::result::Result<Self, D::Error>
    where
        D: serde::Deserializer<'de>,
    {
        const FIELDS: &[&str] = &[
            "id",
            "kind",
            "position",
            "radius",
            "model_id",
            "modelId",
            "orbit_radius",
            "orbitRadius",
            "orbit_parent_id",
            "orbitParentId",
            "orbit_center",
            "orbitCenter",
        ];

        #[allow(clippy::enum_variant_names)]
        enum GeneratedField {
            Id,
            Kind,
            Position,
            Radius,
            ModelId,
            OrbitRadius,
            OrbitParentId,
            OrbitCenter,
            __SkipField__,
        }
        impl<'de> serde::Deserialize<'de> for GeneratedField {
            fn deserialize<D>(deserializer: D) -> std::result::Result<GeneratedField, D::Error>
            where
                D: serde::Deserializer<'de>,
            {
                struct GeneratedVisitor;

                impl serde::de::Visitor<'_> for GeneratedVisitor {
                    type Value = GeneratedField;

                    fn expecting(&self, formatter: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
                        write!(formatter, "expected one of: {:?}", &FIELDS)
                    }

                    #[allow(unused_variables)]
                    fn visit_str<E>(self, value: &str) -> std::result::Result<GeneratedField, E>
                    where
                        E: serde::de::Error,
                    {
                        match value {
                            "id" => Ok(GeneratedField::Id),
                            "kind" => Ok(GeneratedField::Kind),
                            "position" => Ok(GeneratedField::Position),
                            "radius" => Ok(GeneratedField::Radius),
                            "modelId" | "model_id" => Ok(GeneratedField::ModelId),
                            "orbitRadius" | "orbit_radius" => Ok(GeneratedField::OrbitRadius),
                            "orbitParentId" | "orbit_parent_id" => Ok(GeneratedField::OrbitParentId),
                            "orbitCenter" | "orbit_center" => Ok(GeneratedField::OrbitCenter),
                            _ => Ok(GeneratedField::__SkipField__),
                        }
                    }
                }
                deserializer.deserialize_identifier(GeneratedVisitor)
            }
        }
        struct GeneratedVisitor;
        impl<'de> serde::de::Visitor<'de> for GeneratedVisitor {
            type Value = RenderBody;

            fn expecting(&self, formatter: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
                formatter.write_str("struct oncraft.render.v2.RenderBody")
            }

            fn visit_map<V>(self, mut map_: V) -> std::result::Result<RenderBody, V::Error>
                where
                    V: serde::de::MapAccess<'de>,
            {
                let mut id__ = None;
                let mut kind__ = None;
                let mut position__ = None;
                let mut radius__ = None;
                let mut model_id__ = None;
                let mut orbit_radius__ = None;
                let mut orbit_parent_id__ = None;
                let mut orbit_center__ = None;
                while let Some(k) = map_.next_key()? {
                    match k {
                        GeneratedField::Id => {
                            if id__.is_some() {
                                return Err(serde::de::Error::duplicate_field("id"));
                            }
                            id__ = Some(map_.next_value()?);
                        }
                        GeneratedField::Kind => {
                            if kind__.is_some() {
                                return Err(serde::de::Error::duplicate_field("kind"));
                            }
                            kind__ = Some(map_.next_value::<render_body::Kind>()? as i32);
                        }
                        GeneratedField::Position => {
                            if position__.is_some() {
                                return Err(serde::de::Error::duplicate_field("position"));
                            }
                            position__ = map_.next_value()?;
                        }
                        GeneratedField::Radius => {
                            if radius__.is_some() {
                                return Err(serde::de::Error::duplicate_field("radius"));
                            }
                            radius__ = 
                                Some(map_.next_value::<::pbjson::private::NumberDeserialize<_>>()?.0)
                            ;
                        }
                        GeneratedField::ModelId => {
                            if model_id__.is_some() {
                                return Err(serde::de::Error::duplicate_field("modelId"));
                            }
                            model_id__ = Some(map_.next_value()?);
                        }
                        GeneratedField::OrbitRadius => {
                            if orbit_radius__.is_some() {
                                return Err(serde::de::Error::duplicate_field("orbitRadius"));
                            }
                            orbit_radius__ = 
                                map_.next_value::<::std::option::Option<::pbjson::private::NumberDeserialize<_>>>()?.map(|x| x.0)
                            ;
                        }
                        GeneratedField::OrbitParentId => {
                            if orbit_parent_id__.is_some() {
                                return Err(serde::de::Error::duplicate_field("orbitParentId"));
                            }
                            orbit_parent_id__ = map_.next_value()?;
                        }
                        GeneratedField::OrbitCenter => {
                            if orbit_center__.is_some() {
                                return Err(serde::de::Error::duplicate_field("orbitCenter"));
                            }
                            orbit_center__ = map_.next_value()?;
                        }
                        GeneratedField::__SkipField__ => {
                            let _ = map_.next_value::<serde::de::IgnoredAny>()?;
                        }
                    }
                }
                Ok(RenderBody {
                    id: id__.unwrap_or_default(),
                    kind: kind__.unwrap_or_default(),
                    position: position__,
                    radius: radius__.unwrap_or_default(),
                    model_id: model_id__.unwrap_or_default(),
                    orbit_radius: orbit_radius__,
                    orbit_parent_id: orbit_parent_id__,
                    orbit_center: orbit_center__,
                })
            }
        }
        deserializer.deserialize_struct("oncraft.render.v2.RenderBody", FIELDS, GeneratedVisitor)
    }
}
impl serde::Serialize for render_body::Kind {
    #[allow(deprecated)]
    fn serialize<S>(&self, serializer: S) -> std::result::Result<S::Ok, S::Error>
    where
        S: serde::Serializer,
    {
        let variant = match self {
            Self::Planet => "PLANET",
            Self::Moon => "MOON",
            Self::Station => "STATION",
        };
        serializer.serialize_str(variant)
    }
}
impl<'de> serde::Deserialize<'de> for render_body::Kind {
    #[allow(deprecated)]
    fn deserialize<D>(deserializer: D) -> std::result::Result<Self, D::Error>
    where
        D: serde::Deserializer<'de>,
    {
        const FIELDS: &[&str] = &[
            "PLANET",
            "MOON",
            "STATION",
        ];

        struct GeneratedVisitor;

        impl serde::de::Visitor<'_> for GeneratedVisitor {
            type Value = render_body::Kind;

            fn expecting(&self, formatter: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
                write!(formatter, "expected one of: {:?}", &FIELDS)
            }

            fn visit_i64<E>(self, v: i64) -> std::result::Result<Self::Value, E>
            where
                E: serde::de::Error,
            {
                i32::try_from(v)
                    .ok()
                    .and_then(|x| x.try_into().ok())
                    .ok_or_else(|| {
                        serde::de::Error::invalid_value(serde::de::Unexpected::Signed(v), &self)
                    })
            }

            fn visit_u64<E>(self, v: u64) -> std::result::Result<Self::Value, E>
            where
                E: serde::de::Error,
            {
                i32::try_from(v)
                    .ok()
                    .and_then(|x| x.try_into().ok())
                    .ok_or_else(|| {
                        serde::de::Error::invalid_value(serde::de::Unexpected::Unsigned(v), &self)
                    })
            }

            fn visit_str<E>(self, value: &str) -> std::result::Result<Self::Value, E>
            where
                E: serde::de::Error,
            {
                match value {
                    "PLANET" => Ok(render_body::Kind::Planet),
                    "MOON" => Ok(render_body::Kind::Moon),
                    "STATION" => Ok(render_body::Kind::Station),
                    _ => Err(serde::de::Error::unknown_variant(value, FIELDS)),
                }
            }
        }
        deserializer.deserialize_any(GeneratedVisitor)
    }
}
impl serde::Serialize for RenderBoneAttachment {
    #[allow(deprecated)]
    fn serialize<S>(&self, serializer: S) -> std::result::Result<S::Ok, S::Error>
    where
        S: serde::Serializer,
    {
        use serde::ser::SerializeStruct;
        let mut len = 0;
        if !self.bone.is_empty() {
            len += 1;
        }
        if !self.model_id.is_empty() {
            len += 1;
        }
        if self.position.is_some() {
            len += 1;
        }
        if self.rotation.is_some() {
            len += 1;
        }
        if self.scale.is_some() {
            len += 1;
        }
        if self.clip.is_some() {
            len += 1;
        }
        if self.clip_time.is_some() {
            len += 1;
        }
        if self.next_clip.is_some() {
            len += 1;
        }
        if self.next_clip_time.is_some() {
            len += 1;
        }
        if self.blend_weight.is_some() {
            len += 1;
        }
        let mut struct_ser = serializer.serialize_struct("oncraft.render.v2.RenderBoneAttachment", len)?;
        if !self.bone.is_empty() {
            struct_ser.serialize_field("bone", &self.bone)?;
        }
        if !self.model_id.is_empty() {
            struct_ser.serialize_field("modelId", &self.model_id)?;
        }
        if let Some(v) = self.position.as_ref() {
            struct_ser.serialize_field("position", v)?;
        }
        if let Some(v) = self.rotation.as_ref() {
            struct_ser.serialize_field("rotation", v)?;
        }
        if let Some(v) = self.scale.as_ref() {
            struct_ser.serialize_field("scale", v)?;
        }
        if let Some(v) = self.clip.as_ref() {
            struct_ser.serialize_field("clip", v)?;
        }
        if let Some(v) = self.clip_time.as_ref() {
            struct_ser.serialize_field("clipTime", v)?;
        }
        if let Some(v) = self.next_clip.as_ref() {
            struct_ser.serialize_field("nextClip", v)?;
        }
        if let Some(v) = self.next_clip_time.as_ref() {
            struct_ser.serialize_field("nextClipTime", v)?;
        }
        if let Some(v) = self.blend_weight.as_ref() {
            struct_ser.serialize_field("blendWeight", v)?;
        }
        struct_ser.end()
    }
}
impl<'de> serde::Deserialize<'de> for RenderBoneAttachment {
    #[allow(deprecated)]
    fn deserialize<D>(deserializer: D) -> std::result::Result<Self, D::Error>
    where
        D: serde::Deserializer<'de>,
    {
        const FIELDS: &[&str] = &[
            "bone",
            "model_id",
            "modelId",
            "position",
            "rotation",
            "scale",
            "clip",
            "clip_time",
            "clipTime",
            "next_clip",
            "nextClip",
            "next_clip_time",
            "nextClipTime",
            "blend_weight",
            "blendWeight",
        ];

        #[allow(clippy::enum_variant_names)]
        enum GeneratedField {
            Bone,
            ModelId,
            Position,
            Rotation,
            Scale,
            Clip,
            ClipTime,
            NextClip,
            NextClipTime,
            BlendWeight,
            __SkipField__,
        }
        impl<'de> serde::Deserialize<'de> for GeneratedField {
            fn deserialize<D>(deserializer: D) -> std::result::Result<GeneratedField, D::Error>
            where
                D: serde::Deserializer<'de>,
            {
                struct GeneratedVisitor;

                impl serde::de::Visitor<'_> for GeneratedVisitor {
                    type Value = GeneratedField;

                    fn expecting(&self, formatter: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
                        write!(formatter, "expected one of: {:?}", &FIELDS)
                    }

                    #[allow(unused_variables)]
                    fn visit_str<E>(self, value: &str) -> std::result::Result<GeneratedField, E>
                    where
                        E: serde::de::Error,
                    {
                        match value {
                            "bone" => Ok(GeneratedField::Bone),
                            "modelId" | "model_id" => Ok(GeneratedField::ModelId),
                            "position" => Ok(GeneratedField::Position),
                            "rotation" => Ok(GeneratedField::Rotation),
                            "scale" => Ok(GeneratedField::Scale),
                            "clip" => Ok(GeneratedField::Clip),
                            "clipTime" | "clip_time" => Ok(GeneratedField::ClipTime),
                            "nextClip" | "next_clip" => Ok(GeneratedField::NextClip),
                            "nextClipTime" | "next_clip_time" => Ok(GeneratedField::NextClipTime),
                            "blendWeight" | "blend_weight" => Ok(GeneratedField::BlendWeight),
                            _ => Ok(GeneratedField::__SkipField__),
                        }
                    }
                }
                deserializer.deserialize_identifier(GeneratedVisitor)
            }
        }
        struct GeneratedVisitor;
        impl<'de> serde::de::Visitor<'de> for GeneratedVisitor {
            type Value = RenderBoneAttachment;

            fn expecting(&self, formatter: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
                formatter.write_str("struct oncraft.render.v2.RenderBoneAttachment")
            }

            fn visit_map<V>(self, mut map_: V) -> std::result::Result<RenderBoneAttachment, V::Error>
                where
                    V: serde::de::MapAccess<'de>,
            {
                let mut bone__ = None;
                let mut model_id__ = None;
                let mut position__ = None;
                let mut rotation__ = None;
                let mut scale__ = None;
                let mut clip__ = None;
                let mut clip_time__ = None;
                let mut next_clip__ = None;
                let mut next_clip_time__ = None;
                let mut blend_weight__ = None;
                while let Some(k) = map_.next_key()? {
                    match k {
                        GeneratedField::Bone => {
                            if bone__.is_some() {
                                return Err(serde::de::Error::duplicate_field("bone"));
                            }
                            bone__ = Some(map_.next_value()?);
                        }
                        GeneratedField::ModelId => {
                            if model_id__.is_some() {
                                return Err(serde::de::Error::duplicate_field("modelId"));
                            }
                            model_id__ = Some(map_.next_value()?);
                        }
                        GeneratedField::Position => {
                            if position__.is_some() {
                                return Err(serde::de::Error::duplicate_field("position"));
                            }
                            position__ = map_.next_value()?;
                        }
                        GeneratedField::Rotation => {
                            if rotation__.is_some() {
                                return Err(serde::de::Error::duplicate_field("rotation"));
                            }
                            rotation__ = map_.next_value()?;
                        }
                        GeneratedField::Scale => {
                            if scale__.is_some() {
                                return Err(serde::de::Error::duplicate_field("scale"));
                            }
                            scale__ = map_.next_value()?;
                        }
                        GeneratedField::Clip => {
                            if clip__.is_some() {
                                return Err(serde::de::Error::duplicate_field("clip"));
                            }
                            clip__ = map_.next_value()?;
                        }
                        GeneratedField::ClipTime => {
                            if clip_time__.is_some() {
                                return Err(serde::de::Error::duplicate_field("clipTime"));
                            }
                            clip_time__ = 
                                map_.next_value::<::std::option::Option<::pbjson::private::NumberDeserialize<_>>>()?.map(|x| x.0)
                            ;
                        }
                        GeneratedField::NextClip => {
                            if next_clip__.is_some() {
                                return Err(serde::de::Error::duplicate_field("nextClip"));
                            }
                            next_clip__ = map_.next_value()?;
                        }
                        GeneratedField::NextClipTime => {
                            if next_clip_time__.is_some() {
                                return Err(serde::de::Error::duplicate_field("nextClipTime"));
                            }
                            next_clip_time__ = 
                                map_.next_value::<::std::option::Option<::pbjson::private::NumberDeserialize<_>>>()?.map(|x| x.0)
                            ;
                        }
                        GeneratedField::BlendWeight => {
                            if blend_weight__.is_some() {
                                return Err(serde::de::Error::duplicate_field("blendWeight"));
                            }
                            blend_weight__ = 
                                map_.next_value::<::std::option::Option<::pbjson::private::NumberDeserialize<_>>>()?.map(|x| x.0)
                            ;
                        }
                        GeneratedField::__SkipField__ => {
                            let _ = map_.next_value::<serde::de::IgnoredAny>()?;
                        }
                    }
                }
                Ok(RenderBoneAttachment {
                    bone: bone__.unwrap_or_default(),
                    model_id: model_id__.unwrap_or_default(),
                    position: position__,
                    rotation: rotation__,
                    scale: scale__,
                    clip: clip__,
                    clip_time: clip_time__,
                    next_clip: next_clip__,
                    next_clip_time: next_clip_time__,
                    blend_weight: blend_weight__,
                })
            }
        }
        deserializer.deserialize_struct("oncraft.render.v2.RenderBoneAttachment", FIELDS, GeneratedVisitor)
    }
}
impl serde::Serialize for RenderCargo {
    #[allow(deprecated)]
    fn serialize<S>(&self, serializer: S) -> std::result::Result<S::Ok, S::Error>
    where
        S: serde::Serializer,
    {
        use serde::ser::SerializeStruct;
        let mut len = 0;
        if self.used != 0 {
            len += 1;
        }
        if self.capacity != 0 {
            len += 1;
        }
        let mut struct_ser = serializer.serialize_struct("oncraft.render.v2.RenderCargo", len)?;
        if self.used != 0 {
            struct_ser.serialize_field("used", &self.used)?;
        }
        if self.capacity != 0 {
            struct_ser.serialize_field("capacity", &self.capacity)?;
        }
        struct_ser.end()
    }
}
impl<'de> serde::Deserialize<'de> for RenderCargo {
    #[allow(deprecated)]
    fn deserialize<D>(deserializer: D) -> std::result::Result<Self, D::Error>
    where
        D: serde::Deserializer<'de>,
    {
        const FIELDS: &[&str] = &[
            "used",
            "capacity",
        ];

        #[allow(clippy::enum_variant_names)]
        enum GeneratedField {
            Used,
            Capacity,
            __SkipField__,
        }
        impl<'de> serde::Deserialize<'de> for GeneratedField {
            fn deserialize<D>(deserializer: D) -> std::result::Result<GeneratedField, D::Error>
            where
                D: serde::Deserializer<'de>,
            {
                struct GeneratedVisitor;

                impl serde::de::Visitor<'_> for GeneratedVisitor {
                    type Value = GeneratedField;

                    fn expecting(&self, formatter: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
                        write!(formatter, "expected one of: {:?}", &FIELDS)
                    }

                    #[allow(unused_variables)]
                    fn visit_str<E>(self, value: &str) -> std::result::Result<GeneratedField, E>
                    where
                        E: serde::de::Error,
                    {
                        match value {
                            "used" => Ok(GeneratedField::Used),
                            "capacity" => Ok(GeneratedField::Capacity),
                            _ => Ok(GeneratedField::__SkipField__),
                        }
                    }
                }
                deserializer.deserialize_identifier(GeneratedVisitor)
            }
        }
        struct GeneratedVisitor;
        impl<'de> serde::de::Visitor<'de> for GeneratedVisitor {
            type Value = RenderCargo;

            fn expecting(&self, formatter: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
                formatter.write_str("struct oncraft.render.v2.RenderCargo")
            }

            fn visit_map<V>(self, mut map_: V) -> std::result::Result<RenderCargo, V::Error>
                where
                    V: serde::de::MapAccess<'de>,
            {
                let mut used__ = None;
                let mut capacity__ = None;
                while let Some(k) = map_.next_key()? {
                    match k {
                        GeneratedField::Used => {
                            if used__.is_some() {
                                return Err(serde::de::Error::duplicate_field("used"));
                            }
                            used__ = 
                                Some(map_.next_value::<::pbjson::private::NumberDeserialize<_>>()?.0)
                            ;
                        }
                        GeneratedField::Capacity => {
                            if capacity__.is_some() {
                                return Err(serde::de::Error::duplicate_field("capacity"));
                            }
                            capacity__ = 
                                Some(map_.next_value::<::pbjson::private::NumberDeserialize<_>>()?.0)
                            ;
                        }
                        GeneratedField::__SkipField__ => {
                            let _ = map_.next_value::<serde::de::IgnoredAny>()?;
                        }
                    }
                }
                Ok(RenderCargo {
                    used: used__.unwrap_or_default(),
                    capacity: capacity__.unwrap_or_default(),
                })
            }
        }
        deserializer.deserialize_struct("oncraft.render.v2.RenderCargo", FIELDS, GeneratedVisitor)
    }
}
impl serde::Serialize for RenderChoice {
    #[allow(deprecated)]
    fn serialize<S>(&self, serializer: S) -> std::result::Result<S::Ok, S::Error>
    where
        S: serde::Serializer,
    {
        use serde::ser::SerializeStruct;
        let mut len = 0;
        if !self.id.is_empty() {
            len += 1;
        }
        if !self.text.is_empty() {
            len += 1;
        }
        if self.enabled.is_some() {
            len += 1;
        }
        if self.rich_text.is_some() {
            len += 1;
        }
        let mut struct_ser = serializer.serialize_struct("oncraft.render.v2.RenderChoice", len)?;
        if !self.id.is_empty() {
            struct_ser.serialize_field("id", &self.id)?;
        }
        if !self.text.is_empty() {
            struct_ser.serialize_field("text", &self.text)?;
        }
        if let Some(v) = self.enabled.as_ref() {
            struct_ser.serialize_field("enabled", v)?;
        }
        if let Some(v) = self.rich_text.as_ref() {
            struct_ser.serialize_field("richText", v)?;
        }
        struct_ser.end()
    }
}
impl<'de> serde::Deserialize<'de> for RenderChoice {
    #[allow(deprecated)]
    fn deserialize<D>(deserializer: D) -> std::result::Result<Self, D::Error>
    where
        D: serde::Deserializer<'de>,
    {
        const FIELDS: &[&str] = &[
            "id",
            "text",
            "enabled",
            "rich_text",
            "richText",
        ];

        #[allow(clippy::enum_variant_names)]
        enum GeneratedField {
            Id,
            Text,
            Enabled,
            RichText,
            __SkipField__,
        }
        impl<'de> serde::Deserialize<'de> for GeneratedField {
            fn deserialize<D>(deserializer: D) -> std::result::Result<GeneratedField, D::Error>
            where
                D: serde::Deserializer<'de>,
            {
                struct GeneratedVisitor;

                impl serde::de::Visitor<'_> for GeneratedVisitor {
                    type Value = GeneratedField;

                    fn expecting(&self, formatter: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
                        write!(formatter, "expected one of: {:?}", &FIELDS)
                    }

                    #[allow(unused_variables)]
                    fn visit_str<E>(self, value: &str) -> std::result::Result<GeneratedField, E>
                    where
                        E: serde::de::Error,
                    {
                        match value {
                            "id" => Ok(GeneratedField::Id),
                            "text" => Ok(GeneratedField::Text),
                            "enabled" => Ok(GeneratedField::Enabled),
                            "richText" | "rich_text" => Ok(GeneratedField::RichText),
                            _ => Ok(GeneratedField::__SkipField__),
                        }
                    }
                }
                deserializer.deserialize_identifier(GeneratedVisitor)
            }
        }
        struct GeneratedVisitor;
        impl<'de> serde::de::Visitor<'de> for GeneratedVisitor {
            type Value = RenderChoice;

            fn expecting(&self, formatter: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
                formatter.write_str("struct oncraft.render.v2.RenderChoice")
            }

            fn visit_map<V>(self, mut map_: V) -> std::result::Result<RenderChoice, V::Error>
                where
                    V: serde::de::MapAccess<'de>,
            {
                let mut id__ = None;
                let mut text__ = None;
                let mut enabled__ = None;
                let mut rich_text__ = None;
                while let Some(k) = map_.next_key()? {
                    match k {
                        GeneratedField::Id => {
                            if id__.is_some() {
                                return Err(serde::de::Error::duplicate_field("id"));
                            }
                            id__ = Some(map_.next_value()?);
                        }
                        GeneratedField::Text => {
                            if text__.is_some() {
                                return Err(serde::de::Error::duplicate_field("text"));
                            }
                            text__ = Some(map_.next_value()?);
                        }
                        GeneratedField::Enabled => {
                            if enabled__.is_some() {
                                return Err(serde::de::Error::duplicate_field("enabled"));
                            }
                            enabled__ = map_.next_value()?;
                        }
                        GeneratedField::RichText => {
                            if rich_text__.is_some() {
                                return Err(serde::de::Error::duplicate_field("richText"));
                            }
                            rich_text__ = map_.next_value()?;
                        }
                        GeneratedField::__SkipField__ => {
                            let _ = map_.next_value::<serde::de::IgnoredAny>()?;
                        }
                    }
                }
                Ok(RenderChoice {
                    id: id__.unwrap_or_default(),
                    text: text__.unwrap_or_default(),
                    enabled: enabled__,
                    rich_text: rich_text__,
                })
            }
        }
        deserializer.deserialize_struct("oncraft.render.v2.RenderChoice", FIELDS, GeneratedVisitor)
    }
}
impl serde::Serialize for RenderClientHello {
    #[allow(deprecated)]
    fn serialize<S>(&self, serializer: S) -> std::result::Result<S::Ok, S::Error>
    where
        S: serde::Serializer,
    {
        use serde::ser::SerializeStruct;
        let mut len = 0;
        if self.protocol_version != 0 {
            len += 1;
        }
        if !self.capabilities.is_empty() {
            len += 1;
        }
        if !self.client.is_empty() {
            len += 1;
        }
        let mut struct_ser = serializer.serialize_struct("oncraft.render.v2.RenderClientHello", len)?;
        if self.protocol_version != 0 {
            struct_ser.serialize_field("protocolVersion", &self.protocol_version)?;
        }
        if !self.capabilities.is_empty() {
            struct_ser.serialize_field("capabilities", &self.capabilities)?;
        }
        if !self.client.is_empty() {
            struct_ser.serialize_field("client", &self.client)?;
        }
        struct_ser.end()
    }
}
impl<'de> serde::Deserialize<'de> for RenderClientHello {
    #[allow(deprecated)]
    fn deserialize<D>(deserializer: D) -> std::result::Result<Self, D::Error>
    where
        D: serde::Deserializer<'de>,
    {
        const FIELDS: &[&str] = &[
            "protocol_version",
            "protocolVersion",
            "capabilities",
            "client",
        ];

        #[allow(clippy::enum_variant_names)]
        enum GeneratedField {
            ProtocolVersion,
            Capabilities,
            Client,
            __SkipField__,
        }
        impl<'de> serde::Deserialize<'de> for GeneratedField {
            fn deserialize<D>(deserializer: D) -> std::result::Result<GeneratedField, D::Error>
            where
                D: serde::Deserializer<'de>,
            {
                struct GeneratedVisitor;

                impl serde::de::Visitor<'_> for GeneratedVisitor {
                    type Value = GeneratedField;

                    fn expecting(&self, formatter: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
                        write!(formatter, "expected one of: {:?}", &FIELDS)
                    }

                    #[allow(unused_variables)]
                    fn visit_str<E>(self, value: &str) -> std::result::Result<GeneratedField, E>
                    where
                        E: serde::de::Error,
                    {
                        match value {
                            "protocolVersion" | "protocol_version" => Ok(GeneratedField::ProtocolVersion),
                            "capabilities" => Ok(GeneratedField::Capabilities),
                            "client" => Ok(GeneratedField::Client),
                            _ => Ok(GeneratedField::__SkipField__),
                        }
                    }
                }
                deserializer.deserialize_identifier(GeneratedVisitor)
            }
        }
        struct GeneratedVisitor;
        impl<'de> serde::de::Visitor<'de> for GeneratedVisitor {
            type Value = RenderClientHello;

            fn expecting(&self, formatter: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
                formatter.write_str("struct oncraft.render.v2.RenderClientHello")
            }

            fn visit_map<V>(self, mut map_: V) -> std::result::Result<RenderClientHello, V::Error>
                where
                    V: serde::de::MapAccess<'de>,
            {
                let mut protocol_version__ = None;
                let mut capabilities__ = None;
                let mut client__ = None;
                while let Some(k) = map_.next_key()? {
                    match k {
                        GeneratedField::ProtocolVersion => {
                            if protocol_version__.is_some() {
                                return Err(serde::de::Error::duplicate_field("protocolVersion"));
                            }
                            protocol_version__ = 
                                Some(map_.next_value::<::pbjson::private::NumberDeserialize<_>>()?.0)
                            ;
                        }
                        GeneratedField::Capabilities => {
                            if capabilities__.is_some() {
                                return Err(serde::de::Error::duplicate_field("capabilities"));
                            }
                            capabilities__ = Some(map_.next_value()?);
                        }
                        GeneratedField::Client => {
                            if client__.is_some() {
                                return Err(serde::de::Error::duplicate_field("client"));
                            }
                            client__ = Some(map_.next_value()?);
                        }
                        GeneratedField::__SkipField__ => {
                            let _ = map_.next_value::<serde::de::IgnoredAny>()?;
                        }
                    }
                }
                Ok(RenderClientHello {
                    protocol_version: protocol_version__.unwrap_or_default(),
                    capabilities: capabilities__.unwrap_or_default(),
                    client: client__.unwrap_or_default(),
                })
            }
        }
        deserializer.deserialize_struct("oncraft.render.v2.RenderClientHello", FIELDS, GeneratedVisitor)
    }
}
impl serde::Serialize for RenderColor {
    #[allow(deprecated)]
    fn serialize<S>(&self, serializer: S) -> std::result::Result<S::Ok, S::Error>
    where
        S: serde::Serializer,
    {
        use serde::ser::SerializeStruct;
        let mut len = 0;
        if self.r != 0. {
            len += 1;
        }
        if self.g != 0. {
            len += 1;
        }
        if self.b != 0. {
            len += 1;
        }
        if self.a != 0. {
            len += 1;
        }
        let mut struct_ser = serializer.serialize_struct("oncraft.render.v2.RenderColor", len)?;
        if self.r != 0. {
            struct_ser.serialize_field("r", &self.r)?;
        }
        if self.g != 0. {
            struct_ser.serialize_field("g", &self.g)?;
        }
        if self.b != 0. {
            struct_ser.serialize_field("b", &self.b)?;
        }
        if self.a != 0. {
            struct_ser.serialize_field("a", &self.a)?;
        }
        struct_ser.end()
    }
}
impl<'de> serde::Deserialize<'de> for RenderColor {
    #[allow(deprecated)]
    fn deserialize<D>(deserializer: D) -> std::result::Result<Self, D::Error>
    where
        D: serde::Deserializer<'de>,
    {
        const FIELDS: &[&str] = &[
            "r",
            "g",
            "b",
            "a",
        ];

        #[allow(clippy::enum_variant_names)]
        enum GeneratedField {
            R,
            G,
            B,
            A,
            __SkipField__,
        }
        impl<'de> serde::Deserialize<'de> for GeneratedField {
            fn deserialize<D>(deserializer: D) -> std::result::Result<GeneratedField, D::Error>
            where
                D: serde::Deserializer<'de>,
            {
                struct GeneratedVisitor;

                impl serde::de::Visitor<'_> for GeneratedVisitor {
                    type Value = GeneratedField;

                    fn expecting(&self, formatter: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
                        write!(formatter, "expected one of: {:?}", &FIELDS)
                    }

                    #[allow(unused_variables)]
                    fn visit_str<E>(self, value: &str) -> std::result::Result<GeneratedField, E>
                    where
                        E: serde::de::Error,
                    {
                        match value {
                            "r" => Ok(GeneratedField::R),
                            "g" => Ok(GeneratedField::G),
                            "b" => Ok(GeneratedField::B),
                            "a" => Ok(GeneratedField::A),
                            _ => Ok(GeneratedField::__SkipField__),
                        }
                    }
                }
                deserializer.deserialize_identifier(GeneratedVisitor)
            }
        }
        struct GeneratedVisitor;
        impl<'de> serde::de::Visitor<'de> for GeneratedVisitor {
            type Value = RenderColor;

            fn expecting(&self, formatter: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
                formatter.write_str("struct oncraft.render.v2.RenderColor")
            }

            fn visit_map<V>(self, mut map_: V) -> std::result::Result<RenderColor, V::Error>
                where
                    V: serde::de::MapAccess<'de>,
            {
                let mut r__ = None;
                let mut g__ = None;
                let mut b__ = None;
                let mut a__ = None;
                while let Some(k) = map_.next_key()? {
                    match k {
                        GeneratedField::R => {
                            if r__.is_some() {
                                return Err(serde::de::Error::duplicate_field("r"));
                            }
                            r__ = 
                                Some(map_.next_value::<::pbjson::private::NumberDeserialize<_>>()?.0)
                            ;
                        }
                        GeneratedField::G => {
                            if g__.is_some() {
                                return Err(serde::de::Error::duplicate_field("g"));
                            }
                            g__ = 
                                Some(map_.next_value::<::pbjson::private::NumberDeserialize<_>>()?.0)
                            ;
                        }
                        GeneratedField::B => {
                            if b__.is_some() {
                                return Err(serde::de::Error::duplicate_field("b"));
                            }
                            b__ = 
                                Some(map_.next_value::<::pbjson::private::NumberDeserialize<_>>()?.0)
                            ;
                        }
                        GeneratedField::A => {
                            if a__.is_some() {
                                return Err(serde::de::Error::duplicate_field("a"));
                            }
                            a__ = 
                                Some(map_.next_value::<::pbjson::private::NumberDeserialize<_>>()?.0)
                            ;
                        }
                        GeneratedField::__SkipField__ => {
                            let _ = map_.next_value::<serde::de::IgnoredAny>()?;
                        }
                    }
                }
                Ok(RenderColor {
                    r: r__.unwrap_or_default(),
                    g: g__.unwrap_or_default(),
                    b: b__.unwrap_or_default(),
                    a: a__.unwrap_or_default(),
                })
            }
        }
        deserializer.deserialize_struct("oncraft.render.v2.RenderColor", FIELDS, GeneratedVisitor)
    }
}
impl serde::Serialize for RenderCombat {
    #[allow(deprecated)]
    fn serialize<S>(&self, serializer: S) -> std::result::Result<S::Ok, S::Error>
    where
        S: serde::Serializer,
    {
        use serde::ser::SerializeStruct;
        let mut len = 0;
        if self.turn_number != 0 {
            len += 1;
        }
        if self.resolution_ticks_total != 0 {
            len += 1;
        }
        if self.tick_remaining != 0 {
            len += 1;
        }
        if self.shared_target_id.is_some() {
            len += 1;
        }
        if !self.weapon_targets.is_empty() {
            len += 1;
        }
        if !self.last_shots.is_empty() {
            len += 1;
        }
        let mut struct_ser = serializer.serialize_struct("oncraft.render.v2.RenderCombat", len)?;
        if self.turn_number != 0 {
            struct_ser.serialize_field("turnNumber", &self.turn_number)?;
        }
        if self.resolution_ticks_total != 0 {
            struct_ser.serialize_field("resolutionTicksTotal", &self.resolution_ticks_total)?;
        }
        if self.tick_remaining != 0 {
            struct_ser.serialize_field("tickRemaining", &self.tick_remaining)?;
        }
        if let Some(v) = self.shared_target_id.as_ref() {
            struct_ser.serialize_field("sharedTargetId", v)?;
        }
        if !self.weapon_targets.is_empty() {
            struct_ser.serialize_field("weaponTargets", &self.weapon_targets)?;
        }
        if !self.last_shots.is_empty() {
            struct_ser.serialize_field("lastShots", &self.last_shots)?;
        }
        struct_ser.end()
    }
}
impl<'de> serde::Deserialize<'de> for RenderCombat {
    #[allow(deprecated)]
    fn deserialize<D>(deserializer: D) -> std::result::Result<Self, D::Error>
    where
        D: serde::Deserializer<'de>,
    {
        const FIELDS: &[&str] = &[
            "turn_number",
            "turnNumber",
            "resolution_ticks_total",
            "resolutionTicksTotal",
            "tick_remaining",
            "tickRemaining",
            "shared_target_id",
            "sharedTargetId",
            "weapon_targets",
            "weaponTargets",
            "last_shots",
            "lastShots",
        ];

        #[allow(clippy::enum_variant_names)]
        enum GeneratedField {
            TurnNumber,
            ResolutionTicksTotal,
            TickRemaining,
            SharedTargetId,
            WeaponTargets,
            LastShots,
            __SkipField__,
        }
        impl<'de> serde::Deserialize<'de> for GeneratedField {
            fn deserialize<D>(deserializer: D) -> std::result::Result<GeneratedField, D::Error>
            where
                D: serde::Deserializer<'de>,
            {
                struct GeneratedVisitor;

                impl serde::de::Visitor<'_> for GeneratedVisitor {
                    type Value = GeneratedField;

                    fn expecting(&self, formatter: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
                        write!(formatter, "expected one of: {:?}", &FIELDS)
                    }

                    #[allow(unused_variables)]
                    fn visit_str<E>(self, value: &str) -> std::result::Result<GeneratedField, E>
                    where
                        E: serde::de::Error,
                    {
                        match value {
                            "turnNumber" | "turn_number" => Ok(GeneratedField::TurnNumber),
                            "resolutionTicksTotal" | "resolution_ticks_total" => Ok(GeneratedField::ResolutionTicksTotal),
                            "tickRemaining" | "tick_remaining" => Ok(GeneratedField::TickRemaining),
                            "sharedTargetId" | "shared_target_id" => Ok(GeneratedField::SharedTargetId),
                            "weaponTargets" | "weapon_targets" => Ok(GeneratedField::WeaponTargets),
                            "lastShots" | "last_shots" => Ok(GeneratedField::LastShots),
                            _ => Ok(GeneratedField::__SkipField__),
                        }
                    }
                }
                deserializer.deserialize_identifier(GeneratedVisitor)
            }
        }
        struct GeneratedVisitor;
        impl<'de> serde::de::Visitor<'de> for GeneratedVisitor {
            type Value = RenderCombat;

            fn expecting(&self, formatter: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
                formatter.write_str("struct oncraft.render.v2.RenderCombat")
            }

            fn visit_map<V>(self, mut map_: V) -> std::result::Result<RenderCombat, V::Error>
                where
                    V: serde::de::MapAccess<'de>,
            {
                let mut turn_number__ = None;
                let mut resolution_ticks_total__ = None;
                let mut tick_remaining__ = None;
                let mut shared_target_id__ = None;
                let mut weapon_targets__ = None;
                let mut last_shots__ = None;
                while let Some(k) = map_.next_key()? {
                    match k {
                        GeneratedField::TurnNumber => {
                            if turn_number__.is_some() {
                                return Err(serde::de::Error::duplicate_field("turnNumber"));
                            }
                            turn_number__ = 
                                Some(map_.next_value::<::pbjson::private::NumberDeserialize<_>>()?.0)
                            ;
                        }
                        GeneratedField::ResolutionTicksTotal => {
                            if resolution_ticks_total__.is_some() {
                                return Err(serde::de::Error::duplicate_field("resolutionTicksTotal"));
                            }
                            resolution_ticks_total__ = 
                                Some(map_.next_value::<::pbjson::private::NumberDeserialize<_>>()?.0)
                            ;
                        }
                        GeneratedField::TickRemaining => {
                            if tick_remaining__.is_some() {
                                return Err(serde::de::Error::duplicate_field("tickRemaining"));
                            }
                            tick_remaining__ = 
                                Some(map_.next_value::<::pbjson::private::NumberDeserialize<_>>()?.0)
                            ;
                        }
                        GeneratedField::SharedTargetId => {
                            if shared_target_id__.is_some() {
                                return Err(serde::de::Error::duplicate_field("sharedTargetId"));
                            }
                            shared_target_id__ = map_.next_value()?;
                        }
                        GeneratedField::WeaponTargets => {
                            if weapon_targets__.is_some() {
                                return Err(serde::de::Error::duplicate_field("weaponTargets"));
                            }
                            weapon_targets__ = Some(map_.next_value()?);
                        }
                        GeneratedField::LastShots => {
                            if last_shots__.is_some() {
                                return Err(serde::de::Error::duplicate_field("lastShots"));
                            }
                            last_shots__ = Some(map_.next_value()?);
                        }
                        GeneratedField::__SkipField__ => {
                            let _ = map_.next_value::<serde::de::IgnoredAny>()?;
                        }
                    }
                }
                Ok(RenderCombat {
                    turn_number: turn_number__.unwrap_or_default(),
                    resolution_ticks_total: resolution_ticks_total__.unwrap_or_default(),
                    tick_remaining: tick_remaining__.unwrap_or_default(),
                    shared_target_id: shared_target_id__,
                    weapon_targets: weapon_targets__.unwrap_or_default(),
                    last_shots: last_shots__.unwrap_or_default(),
                })
            }
        }
        deserializer.deserialize_struct("oncraft.render.v2.RenderCombat", FIELDS, GeneratedVisitor)
    }
}
impl serde::Serialize for RenderCommand {
    #[allow(deprecated)]
    fn serialize<S>(&self, serializer: S) -> std::result::Result<S::Ok, S::Error>
    where
        S: serde::Serializer,
    {
        use serde::ser::SerializeStruct;
        let mut len = 0;
        if self.schema_version != 0 {
            len += 1;
        }
        if !self.command_id.is_empty() {
            len += 1;
        }
        if self.kind != 0 {
            len += 1;
        }
        if self.x.is_some() {
            len += 1;
        }
        if self.y.is_some() {
            len += 1;
        }
        if self.slot_index.is_some() {
            len += 1;
        }
        if self.target_id.is_some() {
            len += 1;
        }
        if self.session_id.is_some() {
            len += 1;
        }
        if self.choice_id.is_some() {
            len += 1;
        }
        if self.quantity.is_some() {
            len += 1;
        }
        if self.r#type.is_some() {
            len += 1;
        }
        let mut struct_ser = serializer.serialize_struct("oncraft.render.v2.RenderCommand", len)?;
        if self.schema_version != 0 {
            struct_ser.serialize_field("schemaVersion", &self.schema_version)?;
        }
        if !self.command_id.is_empty() {
            struct_ser.serialize_field("commandId", &self.command_id)?;
        }
        if self.kind != 0 {
            let v = RenderCommandKind::try_from(self.kind)
                .map_err(|_| serde::ser::Error::custom(format!("Invalid variant {}", self.kind)))?;
            struct_ser.serialize_field("kind", &v)?;
        }
        if let Some(v) = self.x.as_ref() {
            struct_ser.serialize_field("x", v)?;
        }
        if let Some(v) = self.y.as_ref() {
            struct_ser.serialize_field("y", v)?;
        }
        if let Some(v) = self.slot_index.as_ref() {
            struct_ser.serialize_field("slotIndex", v)?;
        }
        if let Some(v) = self.target_id.as_ref() {
            struct_ser.serialize_field("targetId", v)?;
        }
        if let Some(v) = self.session_id.as_ref() {
            struct_ser.serialize_field("sessionId", v)?;
        }
        if let Some(v) = self.choice_id.as_ref() {
            struct_ser.serialize_field("choiceId", v)?;
        }
        if let Some(v) = self.quantity.as_ref() {
            struct_ser.serialize_field("quantity", v)?;
        }
        if let Some(v) = self.r#type.as_ref() {
            let v = RenderMessageType::try_from(*v)
                .map_err(|_| serde::ser::Error::custom(format!("Invalid variant {}", *v)))?;
            struct_ser.serialize_field("type", &v)?;
        }
        struct_ser.end()
    }
}
impl<'de> serde::Deserialize<'de> for RenderCommand {
    #[allow(deprecated)]
    fn deserialize<D>(deserializer: D) -> std::result::Result<Self, D::Error>
    where
        D: serde::Deserializer<'de>,
    {
        const FIELDS: &[&str] = &[
            "schema_version",
            "schemaVersion",
            "command_id",
            "commandId",
            "kind",
            "x",
            "y",
            "slot_index",
            "slotIndex",
            "target_id",
            "targetId",
            "session_id",
            "sessionId",
            "choice_id",
            "choiceId",
            "quantity",
            "type",
        ];

        #[allow(clippy::enum_variant_names)]
        enum GeneratedField {
            SchemaVersion,
            CommandId,
            Kind,
            X,
            Y,
            SlotIndex,
            TargetId,
            SessionId,
            ChoiceId,
            Quantity,
            Type,
            __SkipField__,
        }
        impl<'de> serde::Deserialize<'de> for GeneratedField {
            fn deserialize<D>(deserializer: D) -> std::result::Result<GeneratedField, D::Error>
            where
                D: serde::Deserializer<'de>,
            {
                struct GeneratedVisitor;

                impl serde::de::Visitor<'_> for GeneratedVisitor {
                    type Value = GeneratedField;

                    fn expecting(&self, formatter: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
                        write!(formatter, "expected one of: {:?}", &FIELDS)
                    }

                    #[allow(unused_variables)]
                    fn visit_str<E>(self, value: &str) -> std::result::Result<GeneratedField, E>
                    where
                        E: serde::de::Error,
                    {
                        match value {
                            "schemaVersion" | "schema_version" => Ok(GeneratedField::SchemaVersion),
                            "commandId" | "command_id" => Ok(GeneratedField::CommandId),
                            "kind" => Ok(GeneratedField::Kind),
                            "x" => Ok(GeneratedField::X),
                            "y" => Ok(GeneratedField::Y),
                            "slotIndex" | "slot_index" => Ok(GeneratedField::SlotIndex),
                            "targetId" | "target_id" => Ok(GeneratedField::TargetId),
                            "sessionId" | "session_id" => Ok(GeneratedField::SessionId),
                            "choiceId" | "choice_id" => Ok(GeneratedField::ChoiceId),
                            "quantity" => Ok(GeneratedField::Quantity),
                            "type" => Ok(GeneratedField::Type),
                            _ => Ok(GeneratedField::__SkipField__),
                        }
                    }
                }
                deserializer.deserialize_identifier(GeneratedVisitor)
            }
        }
        struct GeneratedVisitor;
        impl<'de> serde::de::Visitor<'de> for GeneratedVisitor {
            type Value = RenderCommand;

            fn expecting(&self, formatter: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
                formatter.write_str("struct oncraft.render.v2.RenderCommand")
            }

            fn visit_map<V>(self, mut map_: V) -> std::result::Result<RenderCommand, V::Error>
                where
                    V: serde::de::MapAccess<'de>,
            {
                let mut schema_version__ = None;
                let mut command_id__ = None;
                let mut kind__ = None;
                let mut x__ = None;
                let mut y__ = None;
                let mut slot_index__ = None;
                let mut target_id__ = None;
                let mut session_id__ = None;
                let mut choice_id__ = None;
                let mut quantity__ = None;
                let mut r#type__ = None;
                while let Some(k) = map_.next_key()? {
                    match k {
                        GeneratedField::SchemaVersion => {
                            if schema_version__.is_some() {
                                return Err(serde::de::Error::duplicate_field("schemaVersion"));
                            }
                            schema_version__ = 
                                Some(map_.next_value::<::pbjson::private::NumberDeserialize<_>>()?.0)
                            ;
                        }
                        GeneratedField::CommandId => {
                            if command_id__.is_some() {
                                return Err(serde::de::Error::duplicate_field("commandId"));
                            }
                            command_id__ = Some(map_.next_value()?);
                        }
                        GeneratedField::Kind => {
                            if kind__.is_some() {
                                return Err(serde::de::Error::duplicate_field("kind"));
                            }
                            kind__ = Some(map_.next_value::<RenderCommandKind>()? as i32);
                        }
                        GeneratedField::X => {
                            if x__.is_some() {
                                return Err(serde::de::Error::duplicate_field("x"));
                            }
                            x__ = 
                                map_.next_value::<::std::option::Option<::pbjson::private::NumberDeserialize<_>>>()?.map(|x| x.0)
                            ;
                        }
                        GeneratedField::Y => {
                            if y__.is_some() {
                                return Err(serde::de::Error::duplicate_field("y"));
                            }
                            y__ = 
                                map_.next_value::<::std::option::Option<::pbjson::private::NumberDeserialize<_>>>()?.map(|x| x.0)
                            ;
                        }
                        GeneratedField::SlotIndex => {
                            if slot_index__.is_some() {
                                return Err(serde::de::Error::duplicate_field("slotIndex"));
                            }
                            slot_index__ = 
                                map_.next_value::<::std::option::Option<::pbjson::private::NumberDeserialize<_>>>()?.map(|x| x.0)
                            ;
                        }
                        GeneratedField::TargetId => {
                            if target_id__.is_some() {
                                return Err(serde::de::Error::duplicate_field("targetId"));
                            }
                            target_id__ = map_.next_value()?;
                        }
                        GeneratedField::SessionId => {
                            if session_id__.is_some() {
                                return Err(serde::de::Error::duplicate_field("sessionId"));
                            }
                            session_id__ = map_.next_value()?;
                        }
                        GeneratedField::ChoiceId => {
                            if choice_id__.is_some() {
                                return Err(serde::de::Error::duplicate_field("choiceId"));
                            }
                            choice_id__ = map_.next_value()?;
                        }
                        GeneratedField::Quantity => {
                            if quantity__.is_some() {
                                return Err(serde::de::Error::duplicate_field("quantity"));
                            }
                            quantity__ = 
                                map_.next_value::<::std::option::Option<::pbjson::private::NumberDeserialize<_>>>()?.map(|x| x.0)
                            ;
                        }
                        GeneratedField::Type => {
                            if r#type__.is_some() {
                                return Err(serde::de::Error::duplicate_field("type"));
                            }
                            r#type__ = map_.next_value::<::std::option::Option<RenderMessageType>>()?.map(|x| x as i32);
                        }
                        GeneratedField::__SkipField__ => {
                            let _ = map_.next_value::<serde::de::IgnoredAny>()?;
                        }
                    }
                }
                Ok(RenderCommand {
                    schema_version: schema_version__.unwrap_or_default(),
                    command_id: command_id__.unwrap_or_default(),
                    kind: kind__.unwrap_or_default(),
                    x: x__,
                    y: y__,
                    slot_index: slot_index__,
                    target_id: target_id__,
                    session_id: session_id__,
                    choice_id: choice_id__,
                    quantity: quantity__,
                    r#type: r#type__,
                })
            }
        }
        deserializer.deserialize_struct("oncraft.render.v2.RenderCommand", FIELDS, GeneratedVisitor)
    }
}
impl serde::Serialize for RenderCommandKind {
    #[allow(deprecated)]
    fn serialize<S>(&self, serializer: S) -> std::result::Result<S::Ok, S::Error>
    where
        S: serde::Serializer,
    {
        let variant = match self {
            Self::StartTurn => "START_TURN",
            Self::SetAutopilot => "SET_AUTOPILOT",
            Self::Hyperjump => "HYPERJUMP",
            Self::StartCombat => "START_COMBAT",
            Self::EndCombat => "END_COMBAT",
            Self::SetWeaponTarget => "SET_WEAPON_TARGET",
            Self::ClearWeaponTarget => "CLEAR_WEAPON_TARGET",
            Self::RequestLanding => "REQUEST_LANDING",
            Self::CompleteLanding => "COMPLETE_LANDING",
            Self::Takeoff => "TAKEOFF",
            Self::EnterFacility => "ENTER_FACILITY",
            Self::LeaveFacility => "LEAVE_FACILITY",
            Self::StartHubDialogue => "START_HUB_DIALOGUE",
            Self::ChooseDialogue => "CHOOSE_DIALOGUE",
            Self::CloseDialogue => "CLOSE_DIALOGUE",
            Self::AcceptActivity => "ACCEPT_ACTIVITY",
            Self::ChooseActivity => "CHOOSE_ACTIVITY",
            Self::TurnInActivity => "TURN_IN_ACTIVITY",
            Self::BuyMarketItem => "BUY_MARKET_ITEM",
            Self::SellMarketItem => "SELL_MARKET_ITEM",
            Self::Refuel => "REFUEL",
        };
        serializer.serialize_str(variant)
    }
}
impl<'de> serde::Deserialize<'de> for RenderCommandKind {
    #[allow(deprecated)]
    fn deserialize<D>(deserializer: D) -> std::result::Result<Self, D::Error>
    where
        D: serde::Deserializer<'de>,
    {
        const FIELDS: &[&str] = &[
            "START_TURN",
            "SET_AUTOPILOT",
            "HYPERJUMP",
            "START_COMBAT",
            "END_COMBAT",
            "SET_WEAPON_TARGET",
            "CLEAR_WEAPON_TARGET",
            "REQUEST_LANDING",
            "COMPLETE_LANDING",
            "TAKEOFF",
            "ENTER_FACILITY",
            "LEAVE_FACILITY",
            "START_HUB_DIALOGUE",
            "CHOOSE_DIALOGUE",
            "CLOSE_DIALOGUE",
            "ACCEPT_ACTIVITY",
            "CHOOSE_ACTIVITY",
            "TURN_IN_ACTIVITY",
            "BUY_MARKET_ITEM",
            "SELL_MARKET_ITEM",
            "REFUEL",
        ];

        struct GeneratedVisitor;

        impl serde::de::Visitor<'_> for GeneratedVisitor {
            type Value = RenderCommandKind;

            fn expecting(&self, formatter: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
                write!(formatter, "expected one of: {:?}", &FIELDS)
            }

            fn visit_i64<E>(self, v: i64) -> std::result::Result<Self::Value, E>
            where
                E: serde::de::Error,
            {
                i32::try_from(v)
                    .ok()
                    .and_then(|x| x.try_into().ok())
                    .ok_or_else(|| {
                        serde::de::Error::invalid_value(serde::de::Unexpected::Signed(v), &self)
                    })
            }

            fn visit_u64<E>(self, v: u64) -> std::result::Result<Self::Value, E>
            where
                E: serde::de::Error,
            {
                i32::try_from(v)
                    .ok()
                    .and_then(|x| x.try_into().ok())
                    .ok_or_else(|| {
                        serde::de::Error::invalid_value(serde::de::Unexpected::Unsigned(v), &self)
                    })
            }

            fn visit_str<E>(self, value: &str) -> std::result::Result<Self::Value, E>
            where
                E: serde::de::Error,
            {
                match value {
                    "START_TURN" => Ok(RenderCommandKind::StartTurn),
                    "SET_AUTOPILOT" => Ok(RenderCommandKind::SetAutopilot),
                    "HYPERJUMP" => Ok(RenderCommandKind::Hyperjump),
                    "START_COMBAT" => Ok(RenderCommandKind::StartCombat),
                    "END_COMBAT" => Ok(RenderCommandKind::EndCombat),
                    "SET_WEAPON_TARGET" => Ok(RenderCommandKind::SetWeaponTarget),
                    "CLEAR_WEAPON_TARGET" => Ok(RenderCommandKind::ClearWeaponTarget),
                    "REQUEST_LANDING" => Ok(RenderCommandKind::RequestLanding),
                    "COMPLETE_LANDING" => Ok(RenderCommandKind::CompleteLanding),
                    "TAKEOFF" => Ok(RenderCommandKind::Takeoff),
                    "ENTER_FACILITY" => Ok(RenderCommandKind::EnterFacility),
                    "LEAVE_FACILITY" => Ok(RenderCommandKind::LeaveFacility),
                    "START_HUB_DIALOGUE" => Ok(RenderCommandKind::StartHubDialogue),
                    "CHOOSE_DIALOGUE" => Ok(RenderCommandKind::ChooseDialogue),
                    "CLOSE_DIALOGUE" => Ok(RenderCommandKind::CloseDialogue),
                    "ACCEPT_ACTIVITY" => Ok(RenderCommandKind::AcceptActivity),
                    "CHOOSE_ACTIVITY" => Ok(RenderCommandKind::ChooseActivity),
                    "TURN_IN_ACTIVITY" => Ok(RenderCommandKind::TurnInActivity),
                    "BUY_MARKET_ITEM" => Ok(RenderCommandKind::BuyMarketItem),
                    "SELL_MARKET_ITEM" => Ok(RenderCommandKind::SellMarketItem),
                    "REFUEL" => Ok(RenderCommandKind::Refuel),
                    _ => Err(serde::de::Error::unknown_variant(value, FIELDS)),
                }
            }
        }
        deserializer.deserialize_any(GeneratedVisitor)
    }
}
impl serde::Serialize for RenderDialogue {
    #[allow(deprecated)]
    fn serialize<S>(&self, serializer: S) -> std::result::Result<S::Ok, S::Error>
    where
        S: serde::Serializer,
    {
        use serde::ser::SerializeStruct;
        let mut len = 0;
        if !self.session_id.is_empty() {
            len += 1;
        }
        if !self.dialogue_id.is_empty() {
            len += 1;
        }
        if !self.npc_id.is_empty() {
            len += 1;
        }
        if !self.title.is_empty() {
            len += 1;
        }
        if !self.speaker.is_empty() {
            len += 1;
        }
        if !self.body.is_empty() {
            len += 1;
        }
        if self.image_id.is_some() {
            len += 1;
        }
        if !self.choices.is_empty() {
            len += 1;
        }
        if self.terminal {
            len += 1;
        }
        if self.rich_title.is_some() {
            len += 1;
        }
        if self.rich_speaker.is_some() {
            len += 1;
        }
        if self.rich_body.is_some() {
            len += 1;
        }
        let mut struct_ser = serializer.serialize_struct("oncraft.render.v2.RenderDialogue", len)?;
        if !self.session_id.is_empty() {
            struct_ser.serialize_field("sessionId", &self.session_id)?;
        }
        if !self.dialogue_id.is_empty() {
            struct_ser.serialize_field("dialogueId", &self.dialogue_id)?;
        }
        if !self.npc_id.is_empty() {
            struct_ser.serialize_field("npcId", &self.npc_id)?;
        }
        if !self.title.is_empty() {
            struct_ser.serialize_field("title", &self.title)?;
        }
        if !self.speaker.is_empty() {
            struct_ser.serialize_field("speaker", &self.speaker)?;
        }
        if !self.body.is_empty() {
            struct_ser.serialize_field("body", &self.body)?;
        }
        if let Some(v) = self.image_id.as_ref() {
            struct_ser.serialize_field("imageId", v)?;
        }
        if !self.choices.is_empty() {
            struct_ser.serialize_field("choices", &self.choices)?;
        }
        if self.terminal {
            struct_ser.serialize_field("terminal", &self.terminal)?;
        }
        if let Some(v) = self.rich_title.as_ref() {
            struct_ser.serialize_field("richTitle", v)?;
        }
        if let Some(v) = self.rich_speaker.as_ref() {
            struct_ser.serialize_field("richSpeaker", v)?;
        }
        if let Some(v) = self.rich_body.as_ref() {
            struct_ser.serialize_field("richBody", v)?;
        }
        struct_ser.end()
    }
}
impl<'de> serde::Deserialize<'de> for RenderDialogue {
    #[allow(deprecated)]
    fn deserialize<D>(deserializer: D) -> std::result::Result<Self, D::Error>
    where
        D: serde::Deserializer<'de>,
    {
        const FIELDS: &[&str] = &[
            "session_id",
            "sessionId",
            "dialogue_id",
            "dialogueId",
            "npc_id",
            "npcId",
            "title",
            "speaker",
            "body",
            "image_id",
            "imageId",
            "choices",
            "terminal",
            "rich_title",
            "richTitle",
            "rich_speaker",
            "richSpeaker",
            "rich_body",
            "richBody",
        ];

        #[allow(clippy::enum_variant_names)]
        enum GeneratedField {
            SessionId,
            DialogueId,
            NpcId,
            Title,
            Speaker,
            Body,
            ImageId,
            Choices,
            Terminal,
            RichTitle,
            RichSpeaker,
            RichBody,
            __SkipField__,
        }
        impl<'de> serde::Deserialize<'de> for GeneratedField {
            fn deserialize<D>(deserializer: D) -> std::result::Result<GeneratedField, D::Error>
            where
                D: serde::Deserializer<'de>,
            {
                struct GeneratedVisitor;

                impl serde::de::Visitor<'_> for GeneratedVisitor {
                    type Value = GeneratedField;

                    fn expecting(&self, formatter: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
                        write!(formatter, "expected one of: {:?}", &FIELDS)
                    }

                    #[allow(unused_variables)]
                    fn visit_str<E>(self, value: &str) -> std::result::Result<GeneratedField, E>
                    where
                        E: serde::de::Error,
                    {
                        match value {
                            "sessionId" | "session_id" => Ok(GeneratedField::SessionId),
                            "dialogueId" | "dialogue_id" => Ok(GeneratedField::DialogueId),
                            "npcId" | "npc_id" => Ok(GeneratedField::NpcId),
                            "title" => Ok(GeneratedField::Title),
                            "speaker" => Ok(GeneratedField::Speaker),
                            "body" => Ok(GeneratedField::Body),
                            "imageId" | "image_id" => Ok(GeneratedField::ImageId),
                            "choices" => Ok(GeneratedField::Choices),
                            "terminal" => Ok(GeneratedField::Terminal),
                            "richTitle" | "rich_title" => Ok(GeneratedField::RichTitle),
                            "richSpeaker" | "rich_speaker" => Ok(GeneratedField::RichSpeaker),
                            "richBody" | "rich_body" => Ok(GeneratedField::RichBody),
                            _ => Ok(GeneratedField::__SkipField__),
                        }
                    }
                }
                deserializer.deserialize_identifier(GeneratedVisitor)
            }
        }
        struct GeneratedVisitor;
        impl<'de> serde::de::Visitor<'de> for GeneratedVisitor {
            type Value = RenderDialogue;

            fn expecting(&self, formatter: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
                formatter.write_str("struct oncraft.render.v2.RenderDialogue")
            }

            fn visit_map<V>(self, mut map_: V) -> std::result::Result<RenderDialogue, V::Error>
                where
                    V: serde::de::MapAccess<'de>,
            {
                let mut session_id__ = None;
                let mut dialogue_id__ = None;
                let mut npc_id__ = None;
                let mut title__ = None;
                let mut speaker__ = None;
                let mut body__ = None;
                let mut image_id__ = None;
                let mut choices__ = None;
                let mut terminal__ = None;
                let mut rich_title__ = None;
                let mut rich_speaker__ = None;
                let mut rich_body__ = None;
                while let Some(k) = map_.next_key()? {
                    match k {
                        GeneratedField::SessionId => {
                            if session_id__.is_some() {
                                return Err(serde::de::Error::duplicate_field("sessionId"));
                            }
                            session_id__ = Some(map_.next_value()?);
                        }
                        GeneratedField::DialogueId => {
                            if dialogue_id__.is_some() {
                                return Err(serde::de::Error::duplicate_field("dialogueId"));
                            }
                            dialogue_id__ = Some(map_.next_value()?);
                        }
                        GeneratedField::NpcId => {
                            if npc_id__.is_some() {
                                return Err(serde::de::Error::duplicate_field("npcId"));
                            }
                            npc_id__ = Some(map_.next_value()?);
                        }
                        GeneratedField::Title => {
                            if title__.is_some() {
                                return Err(serde::de::Error::duplicate_field("title"));
                            }
                            title__ = Some(map_.next_value()?);
                        }
                        GeneratedField::Speaker => {
                            if speaker__.is_some() {
                                return Err(serde::de::Error::duplicate_field("speaker"));
                            }
                            speaker__ = Some(map_.next_value()?);
                        }
                        GeneratedField::Body => {
                            if body__.is_some() {
                                return Err(serde::de::Error::duplicate_field("body"));
                            }
                            body__ = Some(map_.next_value()?);
                        }
                        GeneratedField::ImageId => {
                            if image_id__.is_some() {
                                return Err(serde::de::Error::duplicate_field("imageId"));
                            }
                            image_id__ = map_.next_value()?;
                        }
                        GeneratedField::Choices => {
                            if choices__.is_some() {
                                return Err(serde::de::Error::duplicate_field("choices"));
                            }
                            choices__ = Some(map_.next_value()?);
                        }
                        GeneratedField::Terminal => {
                            if terminal__.is_some() {
                                return Err(serde::de::Error::duplicate_field("terminal"));
                            }
                            terminal__ = Some(map_.next_value()?);
                        }
                        GeneratedField::RichTitle => {
                            if rich_title__.is_some() {
                                return Err(serde::de::Error::duplicate_field("richTitle"));
                            }
                            rich_title__ = map_.next_value()?;
                        }
                        GeneratedField::RichSpeaker => {
                            if rich_speaker__.is_some() {
                                return Err(serde::de::Error::duplicate_field("richSpeaker"));
                            }
                            rich_speaker__ = map_.next_value()?;
                        }
                        GeneratedField::RichBody => {
                            if rich_body__.is_some() {
                                return Err(serde::de::Error::duplicate_field("richBody"));
                            }
                            rich_body__ = map_.next_value()?;
                        }
                        GeneratedField::__SkipField__ => {
                            let _ = map_.next_value::<serde::de::IgnoredAny>()?;
                        }
                    }
                }
                Ok(RenderDialogue {
                    session_id: session_id__.unwrap_or_default(),
                    dialogue_id: dialogue_id__.unwrap_or_default(),
                    npc_id: npc_id__.unwrap_or_default(),
                    title: title__.unwrap_or_default(),
                    speaker: speaker__.unwrap_or_default(),
                    body: body__.unwrap_or_default(),
                    image_id: image_id__,
                    choices: choices__.unwrap_or_default(),
                    terminal: terminal__.unwrap_or_default(),
                    rich_title: rich_title__,
                    rich_speaker: rich_speaker__,
                    rich_body: rich_body__,
                })
            }
        }
        deserializer.deserialize_struct("oncraft.render.v2.RenderDialogue", FIELDS, GeneratedVisitor)
    }
}
impl serde::Serialize for RenderEnvelope {
    #[allow(deprecated)]
    fn serialize<S>(&self, serializer: S) -> std::result::Result<S::Ok, S::Error>
    where
        S: serde::Serializer,
    {
        use serde::ser::SerializeStruct;
        let mut len = 0;
        if self.schema_version != 0 {
            len += 1;
        }
        if self.message.is_some() {
            len += 1;
        }
        let mut struct_ser = serializer.serialize_struct("oncraft.render.v2.RenderEnvelope", len)?;
        if self.schema_version != 0 {
            struct_ser.serialize_field("schemaVersion", &self.schema_version)?;
        }
        if let Some(v) = self.message.as_ref() {
            match v {
                render_envelope::Message::Snapshot(v) => {
                    struct_ser.serialize_field("snapshot", v)?;
                }
                render_envelope::Message::Delta(v) => {
                    struct_ser.serialize_field("delta", v)?;
                }
                render_envelope::Message::Ack(v) => {
                    struct_ser.serialize_field("ack", v)?;
                }
                render_envelope::Message::Error(v) => {
                    struct_ser.serialize_field("error", v)?;
                }
                render_envelope::Message::Command(v) => {
                    struct_ser.serialize_field("command", v)?;
                }
                render_envelope::Message::Hello(v) => {
                    struct_ser.serialize_field("hello", v)?;
                }
            }
        }
        struct_ser.end()
    }
}
impl<'de> serde::Deserialize<'de> for RenderEnvelope {
    #[allow(deprecated)]
    fn deserialize<D>(deserializer: D) -> std::result::Result<Self, D::Error>
    where
        D: serde::Deserializer<'de>,
    {
        const FIELDS: &[&str] = &[
            "schema_version",
            "schemaVersion",
            "snapshot",
            "delta",
            "ack",
            "error",
            "command",
            "hello",
        ];

        #[allow(clippy::enum_variant_names)]
        enum GeneratedField {
            SchemaVersion,
            Snapshot,
            Delta,
            Ack,
            Error,
            Command,
            Hello,
            __SkipField__,
        }
        impl<'de> serde::Deserialize<'de> for GeneratedField {
            fn deserialize<D>(deserializer: D) -> std::result::Result<GeneratedField, D::Error>
            where
                D: serde::Deserializer<'de>,
            {
                struct GeneratedVisitor;

                impl serde::de::Visitor<'_> for GeneratedVisitor {
                    type Value = GeneratedField;

                    fn expecting(&self, formatter: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
                        write!(formatter, "expected one of: {:?}", &FIELDS)
                    }

                    #[allow(unused_variables)]
                    fn visit_str<E>(self, value: &str) -> std::result::Result<GeneratedField, E>
                    where
                        E: serde::de::Error,
                    {
                        match value {
                            "schemaVersion" | "schema_version" => Ok(GeneratedField::SchemaVersion),
                            "snapshot" => Ok(GeneratedField::Snapshot),
                            "delta" => Ok(GeneratedField::Delta),
                            "ack" => Ok(GeneratedField::Ack),
                            "error" => Ok(GeneratedField::Error),
                            "command" => Ok(GeneratedField::Command),
                            "hello" => Ok(GeneratedField::Hello),
                            _ => Ok(GeneratedField::__SkipField__),
                        }
                    }
                }
                deserializer.deserialize_identifier(GeneratedVisitor)
            }
        }
        struct GeneratedVisitor;
        impl<'de> serde::de::Visitor<'de> for GeneratedVisitor {
            type Value = RenderEnvelope;

            fn expecting(&self, formatter: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
                formatter.write_str("struct oncraft.render.v2.RenderEnvelope")
            }

            fn visit_map<V>(self, mut map_: V) -> std::result::Result<RenderEnvelope, V::Error>
                where
                    V: serde::de::MapAccess<'de>,
            {
                let mut schema_version__ = None;
                let mut message__ = None;
                while let Some(k) = map_.next_key()? {
                    match k {
                        GeneratedField::SchemaVersion => {
                            if schema_version__.is_some() {
                                return Err(serde::de::Error::duplicate_field("schemaVersion"));
                            }
                            schema_version__ = 
                                Some(map_.next_value::<::pbjson::private::NumberDeserialize<_>>()?.0)
                            ;
                        }
                        GeneratedField::Snapshot => {
                            if message__.is_some() {
                                return Err(serde::de::Error::duplicate_field("snapshot"));
                            }
                            message__ = map_.next_value::<::std::option::Option<_>>()?.map(render_envelope::Message::Snapshot)
;
                        }
                        GeneratedField::Delta => {
                            if message__.is_some() {
                                return Err(serde::de::Error::duplicate_field("delta"));
                            }
                            message__ = map_.next_value::<::std::option::Option<_>>()?.map(render_envelope::Message::Delta)
;
                        }
                        GeneratedField::Ack => {
                            if message__.is_some() {
                                return Err(serde::de::Error::duplicate_field("ack"));
                            }
                            message__ = map_.next_value::<::std::option::Option<_>>()?.map(render_envelope::Message::Ack)
;
                        }
                        GeneratedField::Error => {
                            if message__.is_some() {
                                return Err(serde::de::Error::duplicate_field("error"));
                            }
                            message__ = map_.next_value::<::std::option::Option<_>>()?.map(render_envelope::Message::Error)
;
                        }
                        GeneratedField::Command => {
                            if message__.is_some() {
                                return Err(serde::de::Error::duplicate_field("command"));
                            }
                            message__ = map_.next_value::<::std::option::Option<_>>()?.map(render_envelope::Message::Command)
;
                        }
                        GeneratedField::Hello => {
                            if message__.is_some() {
                                return Err(serde::de::Error::duplicate_field("hello"));
                            }
                            message__ = map_.next_value::<::std::option::Option<_>>()?.map(render_envelope::Message::Hello)
;
                        }
                        GeneratedField::__SkipField__ => {
                            let _ = map_.next_value::<serde::de::IgnoredAny>()?;
                        }
                    }
                }
                Ok(RenderEnvelope {
                    schema_version: schema_version__.unwrap_or_default(),
                    message: message__,
                })
            }
        }
        deserializer.deserialize_struct("oncraft.render.v2.RenderEnvelope", FIELDS, GeneratedVisitor)
    }
}
impl serde::Serialize for RenderFacility {
    #[allow(deprecated)]
    fn serialize<S>(&self, serializer: S) -> std::result::Result<S::Ok, S::Error>
    where
        S: serde::Serializer,
    {
        use serde::ser::SerializeStruct;
        let mut len = 0;
        if !self.id.is_empty() {
            len += 1;
        }
        if !self.name.is_empty() {
            len += 1;
        }
        if !self.kind.is_empty() {
            len += 1;
        }
        if self.hub_dialogue_id.is_some() {
            len += 1;
        }
        if self.hub_npc_id.is_some() {
            len += 1;
        }
        let mut struct_ser = serializer.serialize_struct("oncraft.render.v2.RenderFacility", len)?;
        if !self.id.is_empty() {
            struct_ser.serialize_field("id", &self.id)?;
        }
        if !self.name.is_empty() {
            struct_ser.serialize_field("name", &self.name)?;
        }
        if !self.kind.is_empty() {
            struct_ser.serialize_field("kind", &self.kind)?;
        }
        if let Some(v) = self.hub_dialogue_id.as_ref() {
            struct_ser.serialize_field("hubDialogueId", v)?;
        }
        if let Some(v) = self.hub_npc_id.as_ref() {
            struct_ser.serialize_field("hubNpcId", v)?;
        }
        struct_ser.end()
    }
}
impl<'de> serde::Deserialize<'de> for RenderFacility {
    #[allow(deprecated)]
    fn deserialize<D>(deserializer: D) -> std::result::Result<Self, D::Error>
    where
        D: serde::Deserializer<'de>,
    {
        const FIELDS: &[&str] = &[
            "id",
            "name",
            "kind",
            "hub_dialogue_id",
            "hubDialogueId",
            "hub_npc_id",
            "hubNpcId",
        ];

        #[allow(clippy::enum_variant_names)]
        enum GeneratedField {
            Id,
            Name,
            Kind,
            HubDialogueId,
            HubNpcId,
            __SkipField__,
        }
        impl<'de> serde::Deserialize<'de> for GeneratedField {
            fn deserialize<D>(deserializer: D) -> std::result::Result<GeneratedField, D::Error>
            where
                D: serde::Deserializer<'de>,
            {
                struct GeneratedVisitor;

                impl serde::de::Visitor<'_> for GeneratedVisitor {
                    type Value = GeneratedField;

                    fn expecting(&self, formatter: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
                        write!(formatter, "expected one of: {:?}", &FIELDS)
                    }

                    #[allow(unused_variables)]
                    fn visit_str<E>(self, value: &str) -> std::result::Result<GeneratedField, E>
                    where
                        E: serde::de::Error,
                    {
                        match value {
                            "id" => Ok(GeneratedField::Id),
                            "name" => Ok(GeneratedField::Name),
                            "kind" => Ok(GeneratedField::Kind),
                            "hubDialogueId" | "hub_dialogue_id" => Ok(GeneratedField::HubDialogueId),
                            "hubNpcId" | "hub_npc_id" => Ok(GeneratedField::HubNpcId),
                            _ => Ok(GeneratedField::__SkipField__),
                        }
                    }
                }
                deserializer.deserialize_identifier(GeneratedVisitor)
            }
        }
        struct GeneratedVisitor;
        impl<'de> serde::de::Visitor<'de> for GeneratedVisitor {
            type Value = RenderFacility;

            fn expecting(&self, formatter: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
                formatter.write_str("struct oncraft.render.v2.RenderFacility")
            }

            fn visit_map<V>(self, mut map_: V) -> std::result::Result<RenderFacility, V::Error>
                where
                    V: serde::de::MapAccess<'de>,
            {
                let mut id__ = None;
                let mut name__ = None;
                let mut kind__ = None;
                let mut hub_dialogue_id__ = None;
                let mut hub_npc_id__ = None;
                while let Some(k) = map_.next_key()? {
                    match k {
                        GeneratedField::Id => {
                            if id__.is_some() {
                                return Err(serde::de::Error::duplicate_field("id"));
                            }
                            id__ = Some(map_.next_value()?);
                        }
                        GeneratedField::Name => {
                            if name__.is_some() {
                                return Err(serde::de::Error::duplicate_field("name"));
                            }
                            name__ = Some(map_.next_value()?);
                        }
                        GeneratedField::Kind => {
                            if kind__.is_some() {
                                return Err(serde::de::Error::duplicate_field("kind"));
                            }
                            kind__ = Some(map_.next_value()?);
                        }
                        GeneratedField::HubDialogueId => {
                            if hub_dialogue_id__.is_some() {
                                return Err(serde::de::Error::duplicate_field("hubDialogueId"));
                            }
                            hub_dialogue_id__ = map_.next_value()?;
                        }
                        GeneratedField::HubNpcId => {
                            if hub_npc_id__.is_some() {
                                return Err(serde::de::Error::duplicate_field("hubNpcId"));
                            }
                            hub_npc_id__ = map_.next_value()?;
                        }
                        GeneratedField::__SkipField__ => {
                            let _ = map_.next_value::<serde::de::IgnoredAny>()?;
                        }
                    }
                }
                Ok(RenderFacility {
                    id: id__.unwrap_or_default(),
                    name: name__.unwrap_or_default(),
                    kind: kind__.unwrap_or_default(),
                    hub_dialogue_id: hub_dialogue_id__,
                    hub_npc_id: hub_npc_id__,
                })
            }
        }
        deserializer.deserialize_struct("oncraft.render.v2.RenderFacility", FIELDS, GeneratedVisitor)
    }
}
impl serde::Serialize for RenderFuel {
    #[allow(deprecated)]
    fn serialize<S>(&self, serializer: S) -> std::result::Result<S::Ok, S::Error>
    where
        S: serde::Serializer,
    {
        use serde::ser::SerializeStruct;
        let mut len = 0;
        if self.amount != 0 {
            len += 1;
        }
        if self.capacity != 0 {
            len += 1;
        }
        if self.refuel_cost != 0 {
            len += 1;
        }
        if self.can_refuel {
            len += 1;
        }
        let mut struct_ser = serializer.serialize_struct("oncraft.render.v2.RenderFuel", len)?;
        if self.amount != 0 {
            struct_ser.serialize_field("amount", &self.amount)?;
        }
        if self.capacity != 0 {
            struct_ser.serialize_field("capacity", &self.capacity)?;
        }
        if self.refuel_cost != 0 {
            #[allow(clippy::needless_borrow)]
            #[allow(clippy::needless_borrows_for_generic_args)]
            struct_ser.serialize_field("refuelCost", ToString::to_string(&self.refuel_cost).as_str())?;
        }
        if self.can_refuel {
            struct_ser.serialize_field("canRefuel", &self.can_refuel)?;
        }
        struct_ser.end()
    }
}
impl<'de> serde::Deserialize<'de> for RenderFuel {
    #[allow(deprecated)]
    fn deserialize<D>(deserializer: D) -> std::result::Result<Self, D::Error>
    where
        D: serde::Deserializer<'de>,
    {
        const FIELDS: &[&str] = &[
            "amount",
            "capacity",
            "refuel_cost",
            "refuelCost",
            "can_refuel",
            "canRefuel",
        ];

        #[allow(clippy::enum_variant_names)]
        enum GeneratedField {
            Amount,
            Capacity,
            RefuelCost,
            CanRefuel,
            __SkipField__,
        }
        impl<'de> serde::Deserialize<'de> for GeneratedField {
            fn deserialize<D>(deserializer: D) -> std::result::Result<GeneratedField, D::Error>
            where
                D: serde::Deserializer<'de>,
            {
                struct GeneratedVisitor;

                impl serde::de::Visitor<'_> for GeneratedVisitor {
                    type Value = GeneratedField;

                    fn expecting(&self, formatter: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
                        write!(formatter, "expected one of: {:?}", &FIELDS)
                    }

                    #[allow(unused_variables)]
                    fn visit_str<E>(self, value: &str) -> std::result::Result<GeneratedField, E>
                    where
                        E: serde::de::Error,
                    {
                        match value {
                            "amount" => Ok(GeneratedField::Amount),
                            "capacity" => Ok(GeneratedField::Capacity),
                            "refuelCost" | "refuel_cost" => Ok(GeneratedField::RefuelCost),
                            "canRefuel" | "can_refuel" => Ok(GeneratedField::CanRefuel),
                            _ => Ok(GeneratedField::__SkipField__),
                        }
                    }
                }
                deserializer.deserialize_identifier(GeneratedVisitor)
            }
        }
        struct GeneratedVisitor;
        impl<'de> serde::de::Visitor<'de> for GeneratedVisitor {
            type Value = RenderFuel;

            fn expecting(&self, formatter: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
                formatter.write_str("struct oncraft.render.v2.RenderFuel")
            }

            fn visit_map<V>(self, mut map_: V) -> std::result::Result<RenderFuel, V::Error>
                where
                    V: serde::de::MapAccess<'de>,
            {
                let mut amount__ = None;
                let mut capacity__ = None;
                let mut refuel_cost__ = None;
                let mut can_refuel__ = None;
                while let Some(k) = map_.next_key()? {
                    match k {
                        GeneratedField::Amount => {
                            if amount__.is_some() {
                                return Err(serde::de::Error::duplicate_field("amount"));
                            }
                            amount__ = 
                                Some(map_.next_value::<::pbjson::private::NumberDeserialize<_>>()?.0)
                            ;
                        }
                        GeneratedField::Capacity => {
                            if capacity__.is_some() {
                                return Err(serde::de::Error::duplicate_field("capacity"));
                            }
                            capacity__ = 
                                Some(map_.next_value::<::pbjson::private::NumberDeserialize<_>>()?.0)
                            ;
                        }
                        GeneratedField::RefuelCost => {
                            if refuel_cost__.is_some() {
                                return Err(serde::de::Error::duplicate_field("refuelCost"));
                            }
                            refuel_cost__ = 
                                Some(map_.next_value::<::pbjson::private::NumberDeserialize<_>>()?.0)
                            ;
                        }
                        GeneratedField::CanRefuel => {
                            if can_refuel__.is_some() {
                                return Err(serde::de::Error::duplicate_field("canRefuel"));
                            }
                            can_refuel__ = Some(map_.next_value()?);
                        }
                        GeneratedField::__SkipField__ => {
                            let _ = map_.next_value::<serde::de::IgnoredAny>()?;
                        }
                    }
                }
                Ok(RenderFuel {
                    amount: amount__.unwrap_or_default(),
                    capacity: capacity__.unwrap_or_default(),
                    refuel_cost: refuel_cost__.unwrap_or_default(),
                    can_refuel: can_refuel__.unwrap_or_default(),
                })
            }
        }
        deserializer.deserialize_struct("oncraft.render.v2.RenderFuel", FIELDS, GeneratedVisitor)
    }
}
impl serde::Serialize for RenderInteraction {
    #[allow(deprecated)]
    fn serialize<S>(&self, serializer: S) -> std::result::Result<S::Ok, S::Error>
    where
        S: serde::Serializer,
    {
        use serde::ser::SerializeStruct;
        let mut len = 0;
        if self.credits != 0 {
            len += 1;
        }
        if self.player.is_some() {
            len += 1;
        }
        if self.dialogue.is_some() {
            len += 1;
        }
        if !self.activities.is_empty() {
            len += 1;
        }
        if self.market.is_some() {
            len += 1;
        }
        if self.fuel.is_some() {
            len += 1;
        }
        if self.cargo.is_some() {
            len += 1;
        }
        let mut struct_ser = serializer.serialize_struct("oncraft.render.v2.RenderInteraction", len)?;
        if self.credits != 0 {
            #[allow(clippy::needless_borrow)]
            #[allow(clippy::needless_borrows_for_generic_args)]
            struct_ser.serialize_field("credits", ToString::to_string(&self.credits).as_str())?;
        }
        if let Some(v) = self.player.as_ref() {
            struct_ser.serialize_field("player", v)?;
        }
        if let Some(v) = self.dialogue.as_ref() {
            struct_ser.serialize_field("dialogue", v)?;
        }
        if !self.activities.is_empty() {
            struct_ser.serialize_field("activities", &self.activities)?;
        }
        if let Some(v) = self.market.as_ref() {
            struct_ser.serialize_field("market", v)?;
        }
        if let Some(v) = self.fuel.as_ref() {
            struct_ser.serialize_field("fuel", v)?;
        }
        if let Some(v) = self.cargo.as_ref() {
            struct_ser.serialize_field("cargo", v)?;
        }
        struct_ser.end()
    }
}
impl<'de> serde::Deserialize<'de> for RenderInteraction {
    #[allow(deprecated)]
    fn deserialize<D>(deserializer: D) -> std::result::Result<Self, D::Error>
    where
        D: serde::Deserializer<'de>,
    {
        const FIELDS: &[&str] = &[
            "credits",
            "player",
            "dialogue",
            "activities",
            "market",
            "fuel",
            "cargo",
        ];

        #[allow(clippy::enum_variant_names)]
        enum GeneratedField {
            Credits,
            Player,
            Dialogue,
            Activities,
            Market,
            Fuel,
            Cargo,
            __SkipField__,
        }
        impl<'de> serde::Deserialize<'de> for GeneratedField {
            fn deserialize<D>(deserializer: D) -> std::result::Result<GeneratedField, D::Error>
            where
                D: serde::Deserializer<'de>,
            {
                struct GeneratedVisitor;

                impl serde::de::Visitor<'_> for GeneratedVisitor {
                    type Value = GeneratedField;

                    fn expecting(&self, formatter: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
                        write!(formatter, "expected one of: {:?}", &FIELDS)
                    }

                    #[allow(unused_variables)]
                    fn visit_str<E>(self, value: &str) -> std::result::Result<GeneratedField, E>
                    where
                        E: serde::de::Error,
                    {
                        match value {
                            "credits" => Ok(GeneratedField::Credits),
                            "player" => Ok(GeneratedField::Player),
                            "dialogue" => Ok(GeneratedField::Dialogue),
                            "activities" => Ok(GeneratedField::Activities),
                            "market" => Ok(GeneratedField::Market),
                            "fuel" => Ok(GeneratedField::Fuel),
                            "cargo" => Ok(GeneratedField::Cargo),
                            _ => Ok(GeneratedField::__SkipField__),
                        }
                    }
                }
                deserializer.deserialize_identifier(GeneratedVisitor)
            }
        }
        struct GeneratedVisitor;
        impl<'de> serde::de::Visitor<'de> for GeneratedVisitor {
            type Value = RenderInteraction;

            fn expecting(&self, formatter: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
                formatter.write_str("struct oncraft.render.v2.RenderInteraction")
            }

            fn visit_map<V>(self, mut map_: V) -> std::result::Result<RenderInteraction, V::Error>
                where
                    V: serde::de::MapAccess<'de>,
            {
                let mut credits__ = None;
                let mut player__ = None;
                let mut dialogue__ = None;
                let mut activities__ = None;
                let mut market__ = None;
                let mut fuel__ = None;
                let mut cargo__ = None;
                while let Some(k) = map_.next_key()? {
                    match k {
                        GeneratedField::Credits => {
                            if credits__.is_some() {
                                return Err(serde::de::Error::duplicate_field("credits"));
                            }
                            credits__ = 
                                Some(map_.next_value::<::pbjson::private::NumberDeserialize<_>>()?.0)
                            ;
                        }
                        GeneratedField::Player => {
                            if player__.is_some() {
                                return Err(serde::de::Error::duplicate_field("player"));
                            }
                            player__ = map_.next_value()?;
                        }
                        GeneratedField::Dialogue => {
                            if dialogue__.is_some() {
                                return Err(serde::de::Error::duplicate_field("dialogue"));
                            }
                            dialogue__ = map_.next_value()?;
                        }
                        GeneratedField::Activities => {
                            if activities__.is_some() {
                                return Err(serde::de::Error::duplicate_field("activities"));
                            }
                            activities__ = Some(map_.next_value()?);
                        }
                        GeneratedField::Market => {
                            if market__.is_some() {
                                return Err(serde::de::Error::duplicate_field("market"));
                            }
                            market__ = map_.next_value()?;
                        }
                        GeneratedField::Fuel => {
                            if fuel__.is_some() {
                                return Err(serde::de::Error::duplicate_field("fuel"));
                            }
                            fuel__ = map_.next_value()?;
                        }
                        GeneratedField::Cargo => {
                            if cargo__.is_some() {
                                return Err(serde::de::Error::duplicate_field("cargo"));
                            }
                            cargo__ = map_.next_value()?;
                        }
                        GeneratedField::__SkipField__ => {
                            let _ = map_.next_value::<serde::de::IgnoredAny>()?;
                        }
                    }
                }
                Ok(RenderInteraction {
                    credits: credits__.unwrap_or_default(),
                    player: player__,
                    dialogue: dialogue__,
                    activities: activities__.unwrap_or_default(),
                    market: market__,
                    fuel: fuel__,
                    cargo: cargo__,
                })
            }
        }
        deserializer.deserialize_struct("oncraft.render.v2.RenderInteraction", FIELDS, GeneratedVisitor)
    }
}
impl serde::Serialize for RenderItemReward {
    #[allow(deprecated)]
    fn serialize<S>(&self, serializer: S) -> std::result::Result<S::Ok, S::Error>
    where
        S: serde::Serializer,
    {
        use serde::ser::SerializeStruct;
        let mut len = 0;
        if !self.item_id.is_empty() {
            len += 1;
        }
        if self.count != 0 {
            len += 1;
        }
        let mut struct_ser = serializer.serialize_struct("oncraft.render.v2.RenderItemReward", len)?;
        if !self.item_id.is_empty() {
            struct_ser.serialize_field("itemId", &self.item_id)?;
        }
        if self.count != 0 {
            struct_ser.serialize_field("count", &self.count)?;
        }
        struct_ser.end()
    }
}
impl<'de> serde::Deserialize<'de> for RenderItemReward {
    #[allow(deprecated)]
    fn deserialize<D>(deserializer: D) -> std::result::Result<Self, D::Error>
    where
        D: serde::Deserializer<'de>,
    {
        const FIELDS: &[&str] = &[
            "item_id",
            "itemId",
            "count",
        ];

        #[allow(clippy::enum_variant_names)]
        enum GeneratedField {
            ItemId,
            Count,
            __SkipField__,
        }
        impl<'de> serde::Deserialize<'de> for GeneratedField {
            fn deserialize<D>(deserializer: D) -> std::result::Result<GeneratedField, D::Error>
            where
                D: serde::Deserializer<'de>,
            {
                struct GeneratedVisitor;

                impl serde::de::Visitor<'_> for GeneratedVisitor {
                    type Value = GeneratedField;

                    fn expecting(&self, formatter: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
                        write!(formatter, "expected one of: {:?}", &FIELDS)
                    }

                    #[allow(unused_variables)]
                    fn visit_str<E>(self, value: &str) -> std::result::Result<GeneratedField, E>
                    where
                        E: serde::de::Error,
                    {
                        match value {
                            "itemId" | "item_id" => Ok(GeneratedField::ItemId),
                            "count" => Ok(GeneratedField::Count),
                            _ => Ok(GeneratedField::__SkipField__),
                        }
                    }
                }
                deserializer.deserialize_identifier(GeneratedVisitor)
            }
        }
        struct GeneratedVisitor;
        impl<'de> serde::de::Visitor<'de> for GeneratedVisitor {
            type Value = RenderItemReward;

            fn expecting(&self, formatter: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
                formatter.write_str("struct oncraft.render.v2.RenderItemReward")
            }

            fn visit_map<V>(self, mut map_: V) -> std::result::Result<RenderItemReward, V::Error>
                where
                    V: serde::de::MapAccess<'de>,
            {
                let mut item_id__ = None;
                let mut count__ = None;
                while let Some(k) = map_.next_key()? {
                    match k {
                        GeneratedField::ItemId => {
                            if item_id__.is_some() {
                                return Err(serde::de::Error::duplicate_field("itemId"));
                            }
                            item_id__ = Some(map_.next_value()?);
                        }
                        GeneratedField::Count => {
                            if count__.is_some() {
                                return Err(serde::de::Error::duplicate_field("count"));
                            }
                            count__ = 
                                Some(map_.next_value::<::pbjson::private::NumberDeserialize<_>>()?.0)
                            ;
                        }
                        GeneratedField::__SkipField__ => {
                            let _ = map_.next_value::<serde::de::IgnoredAny>()?;
                        }
                    }
                }
                Ok(RenderItemReward {
                    item_id: item_id__.unwrap_or_default(),
                    count: count__.unwrap_or_default(),
                })
            }
        }
        deserializer.deserialize_struct("oncraft.render.v2.RenderItemReward", FIELDS, GeneratedVisitor)
    }
}
impl serde::Serialize for RenderJumpPoint {
    #[allow(deprecated)]
    fn serialize<S>(&self, serializer: S) -> std::result::Result<S::Ok, S::Error>
    where
        S: serde::Serializer,
    {
        use serde::ser::SerializeStruct;
        let mut len = 0;
        if !self.id.is_empty() {
            len += 1;
        }
        if !self.target_system_id.is_empty() {
            len += 1;
        }
        if self.position.is_some() {
            len += 1;
        }
        if self.radius != 0. {
            len += 1;
        }
        let mut struct_ser = serializer.serialize_struct("oncraft.render.v2.RenderJumpPoint", len)?;
        if !self.id.is_empty() {
            struct_ser.serialize_field("id", &self.id)?;
        }
        if !self.target_system_id.is_empty() {
            struct_ser.serialize_field("targetSystemId", &self.target_system_id)?;
        }
        if let Some(v) = self.position.as_ref() {
            struct_ser.serialize_field("position", v)?;
        }
        if self.radius != 0. {
            struct_ser.serialize_field("radius", &self.radius)?;
        }
        struct_ser.end()
    }
}
impl<'de> serde::Deserialize<'de> for RenderJumpPoint {
    #[allow(deprecated)]
    fn deserialize<D>(deserializer: D) -> std::result::Result<Self, D::Error>
    where
        D: serde::Deserializer<'de>,
    {
        const FIELDS: &[&str] = &[
            "id",
            "target_system_id",
            "targetSystemId",
            "position",
            "radius",
        ];

        #[allow(clippy::enum_variant_names)]
        enum GeneratedField {
            Id,
            TargetSystemId,
            Position,
            Radius,
            __SkipField__,
        }
        impl<'de> serde::Deserialize<'de> for GeneratedField {
            fn deserialize<D>(deserializer: D) -> std::result::Result<GeneratedField, D::Error>
            where
                D: serde::Deserializer<'de>,
            {
                struct GeneratedVisitor;

                impl serde::de::Visitor<'_> for GeneratedVisitor {
                    type Value = GeneratedField;

                    fn expecting(&self, formatter: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
                        write!(formatter, "expected one of: {:?}", &FIELDS)
                    }

                    #[allow(unused_variables)]
                    fn visit_str<E>(self, value: &str) -> std::result::Result<GeneratedField, E>
                    where
                        E: serde::de::Error,
                    {
                        match value {
                            "id" => Ok(GeneratedField::Id),
                            "targetSystemId" | "target_system_id" => Ok(GeneratedField::TargetSystemId),
                            "position" => Ok(GeneratedField::Position),
                            "radius" => Ok(GeneratedField::Radius),
                            _ => Ok(GeneratedField::__SkipField__),
                        }
                    }
                }
                deserializer.deserialize_identifier(GeneratedVisitor)
            }
        }
        struct GeneratedVisitor;
        impl<'de> serde::de::Visitor<'de> for GeneratedVisitor {
            type Value = RenderJumpPoint;

            fn expecting(&self, formatter: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
                formatter.write_str("struct oncraft.render.v2.RenderJumpPoint")
            }

            fn visit_map<V>(self, mut map_: V) -> std::result::Result<RenderJumpPoint, V::Error>
                where
                    V: serde::de::MapAccess<'de>,
            {
                let mut id__ = None;
                let mut target_system_id__ = None;
                let mut position__ = None;
                let mut radius__ = None;
                while let Some(k) = map_.next_key()? {
                    match k {
                        GeneratedField::Id => {
                            if id__.is_some() {
                                return Err(serde::de::Error::duplicate_field("id"));
                            }
                            id__ = Some(map_.next_value()?);
                        }
                        GeneratedField::TargetSystemId => {
                            if target_system_id__.is_some() {
                                return Err(serde::de::Error::duplicate_field("targetSystemId"));
                            }
                            target_system_id__ = Some(map_.next_value()?);
                        }
                        GeneratedField::Position => {
                            if position__.is_some() {
                                return Err(serde::de::Error::duplicate_field("position"));
                            }
                            position__ = map_.next_value()?;
                        }
                        GeneratedField::Radius => {
                            if radius__.is_some() {
                                return Err(serde::de::Error::duplicate_field("radius"));
                            }
                            radius__ = 
                                Some(map_.next_value::<::pbjson::private::NumberDeserialize<_>>()?.0)
                            ;
                        }
                        GeneratedField::__SkipField__ => {
                            let _ = map_.next_value::<serde::de::IgnoredAny>()?;
                        }
                    }
                }
                Ok(RenderJumpPoint {
                    id: id__.unwrap_or_default(),
                    target_system_id: target_system_id__.unwrap_or_default(),
                    position: position__,
                    radius: radius__.unwrap_or_default(),
                })
            }
        }
        deserializer.deserialize_struct("oncraft.render.v2.RenderJumpPoint", FIELDS, GeneratedVisitor)
    }
}
impl serde::Serialize for RenderLanding {
    #[allow(deprecated)]
    fn serialize<S>(&self, serializer: S) -> std::result::Result<S::Ok, S::Error>
    where
        S: serde::Serializer,
    {
        use serde::ser::SerializeStruct;
        let mut len = 0;
        if !self.target_id.is_empty() {
            len += 1;
        }
        if self.request_tick != 0 {
            len += 1;
        }
        let mut struct_ser = serializer.serialize_struct("oncraft.render.v2.RenderLanding", len)?;
        if !self.target_id.is_empty() {
            struct_ser.serialize_field("targetId", &self.target_id)?;
        }
        if self.request_tick != 0 {
            #[allow(clippy::needless_borrow)]
            #[allow(clippy::needless_borrows_for_generic_args)]
            struct_ser.serialize_field("requestTick", ToString::to_string(&self.request_tick).as_str())?;
        }
        struct_ser.end()
    }
}
impl<'de> serde::Deserialize<'de> for RenderLanding {
    #[allow(deprecated)]
    fn deserialize<D>(deserializer: D) -> std::result::Result<Self, D::Error>
    where
        D: serde::Deserializer<'de>,
    {
        const FIELDS: &[&str] = &[
            "target_id",
            "targetId",
            "request_tick",
            "requestTick",
        ];

        #[allow(clippy::enum_variant_names)]
        enum GeneratedField {
            TargetId,
            RequestTick,
            __SkipField__,
        }
        impl<'de> serde::Deserialize<'de> for GeneratedField {
            fn deserialize<D>(deserializer: D) -> std::result::Result<GeneratedField, D::Error>
            where
                D: serde::Deserializer<'de>,
            {
                struct GeneratedVisitor;

                impl serde::de::Visitor<'_> for GeneratedVisitor {
                    type Value = GeneratedField;

                    fn expecting(&self, formatter: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
                        write!(formatter, "expected one of: {:?}", &FIELDS)
                    }

                    #[allow(unused_variables)]
                    fn visit_str<E>(self, value: &str) -> std::result::Result<GeneratedField, E>
                    where
                        E: serde::de::Error,
                    {
                        match value {
                            "targetId" | "target_id" => Ok(GeneratedField::TargetId),
                            "requestTick" | "request_tick" => Ok(GeneratedField::RequestTick),
                            _ => Ok(GeneratedField::__SkipField__),
                        }
                    }
                }
                deserializer.deserialize_identifier(GeneratedVisitor)
            }
        }
        struct GeneratedVisitor;
        impl<'de> serde::de::Visitor<'de> for GeneratedVisitor {
            type Value = RenderLanding;

            fn expecting(&self, formatter: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
                formatter.write_str("struct oncraft.render.v2.RenderLanding")
            }

            fn visit_map<V>(self, mut map_: V) -> std::result::Result<RenderLanding, V::Error>
                where
                    V: serde::de::MapAccess<'de>,
            {
                let mut target_id__ = None;
                let mut request_tick__ = None;
                while let Some(k) = map_.next_key()? {
                    match k {
                        GeneratedField::TargetId => {
                            if target_id__.is_some() {
                                return Err(serde::de::Error::duplicate_field("targetId"));
                            }
                            target_id__ = Some(map_.next_value()?);
                        }
                        GeneratedField::RequestTick => {
                            if request_tick__.is_some() {
                                return Err(serde::de::Error::duplicate_field("requestTick"));
                            }
                            request_tick__ = 
                                Some(map_.next_value::<::pbjson::private::NumberDeserialize<_>>()?.0)
                            ;
                        }
                        GeneratedField::__SkipField__ => {
                            let _ = map_.next_value::<serde::de::IgnoredAny>()?;
                        }
                    }
                }
                Ok(RenderLanding {
                    target_id: target_id__.unwrap_or_default(),
                    request_tick: request_tick__.unwrap_or_default(),
                })
            }
        }
        deserializer.deserialize_struct("oncraft.render.v2.RenderLanding", FIELDS, GeneratedVisitor)
    }
}
impl serde::Serialize for RenderLocation {
    #[allow(deprecated)]
    fn serialize<S>(&self, serializer: S) -> std::result::Result<S::Ok, S::Error>
    where
        S: serde::Serializer,
    {
        use serde::ser::SerializeStruct;
        let mut len = 0;
        if self.kind != 0 {
            len += 1;
        }
        if !self.system_id.is_empty() {
            len += 1;
        }
        if self.planet_id.is_some() {
            len += 1;
        }
        if self.facility_id.is_some() {
            len += 1;
        }
        if !self.facilities.is_empty() {
            len += 1;
        }
        if !self.landable_target_ids.is_empty() {
            len += 1;
        }
        if self.pending_landing.is_some() {
            len += 1;
        }
        let mut struct_ser = serializer.serialize_struct("oncraft.render.v2.RenderLocation", len)?;
        if self.kind != 0 {
            let v = render_location::Kind::try_from(self.kind)
                .map_err(|_| serde::ser::Error::custom(format!("Invalid variant {}", self.kind)))?;
            struct_ser.serialize_field("kind", &v)?;
        }
        if !self.system_id.is_empty() {
            struct_ser.serialize_field("systemId", &self.system_id)?;
        }
        if let Some(v) = self.planet_id.as_ref() {
            struct_ser.serialize_field("planetId", v)?;
        }
        if let Some(v) = self.facility_id.as_ref() {
            struct_ser.serialize_field("facilityId", v)?;
        }
        if !self.facilities.is_empty() {
            struct_ser.serialize_field("facilities", &self.facilities)?;
        }
        if !self.landable_target_ids.is_empty() {
            struct_ser.serialize_field("landableTargetIds", &self.landable_target_ids)?;
        }
        if let Some(v) = self.pending_landing.as_ref() {
            struct_ser.serialize_field("pendingLanding", v)?;
        }
        struct_ser.end()
    }
}
impl<'de> serde::Deserialize<'de> for RenderLocation {
    #[allow(deprecated)]
    fn deserialize<D>(deserializer: D) -> std::result::Result<Self, D::Error>
    where
        D: serde::Deserializer<'de>,
    {
        const FIELDS: &[&str] = &[
            "kind",
            "system_id",
            "systemId",
            "planet_id",
            "planetId",
            "facility_id",
            "facilityId",
            "facilities",
            "landable_target_ids",
            "landableTargetIds",
            "pending_landing",
            "pendingLanding",
        ];

        #[allow(clippy::enum_variant_names)]
        enum GeneratedField {
            Kind,
            SystemId,
            PlanetId,
            FacilityId,
            Facilities,
            LandableTargetIds,
            PendingLanding,
            __SkipField__,
        }
        impl<'de> serde::Deserialize<'de> for GeneratedField {
            fn deserialize<D>(deserializer: D) -> std::result::Result<GeneratedField, D::Error>
            where
                D: serde::Deserializer<'de>,
            {
                struct GeneratedVisitor;

                impl serde::de::Visitor<'_> for GeneratedVisitor {
                    type Value = GeneratedField;

                    fn expecting(&self, formatter: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
                        write!(formatter, "expected one of: {:?}", &FIELDS)
                    }

                    #[allow(unused_variables)]
                    fn visit_str<E>(self, value: &str) -> std::result::Result<GeneratedField, E>
                    where
                        E: serde::de::Error,
                    {
                        match value {
                            "kind" => Ok(GeneratedField::Kind),
                            "systemId" | "system_id" => Ok(GeneratedField::SystemId),
                            "planetId" | "planet_id" => Ok(GeneratedField::PlanetId),
                            "facilityId" | "facility_id" => Ok(GeneratedField::FacilityId),
                            "facilities" => Ok(GeneratedField::Facilities),
                            "landableTargetIds" | "landable_target_ids" => Ok(GeneratedField::LandableTargetIds),
                            "pendingLanding" | "pending_landing" => Ok(GeneratedField::PendingLanding),
                            _ => Ok(GeneratedField::__SkipField__),
                        }
                    }
                }
                deserializer.deserialize_identifier(GeneratedVisitor)
            }
        }
        struct GeneratedVisitor;
        impl<'de> serde::de::Visitor<'de> for GeneratedVisitor {
            type Value = RenderLocation;

            fn expecting(&self, formatter: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
                formatter.write_str("struct oncraft.render.v2.RenderLocation")
            }

            fn visit_map<V>(self, mut map_: V) -> std::result::Result<RenderLocation, V::Error>
                where
                    V: serde::de::MapAccess<'de>,
            {
                let mut kind__ = None;
                let mut system_id__ = None;
                let mut planet_id__ = None;
                let mut facility_id__ = None;
                let mut facilities__ = None;
                let mut landable_target_ids__ = None;
                let mut pending_landing__ = None;
                while let Some(k) = map_.next_key()? {
                    match k {
                        GeneratedField::Kind => {
                            if kind__.is_some() {
                                return Err(serde::de::Error::duplicate_field("kind"));
                            }
                            kind__ = Some(map_.next_value::<render_location::Kind>()? as i32);
                        }
                        GeneratedField::SystemId => {
                            if system_id__.is_some() {
                                return Err(serde::de::Error::duplicate_field("systemId"));
                            }
                            system_id__ = Some(map_.next_value()?);
                        }
                        GeneratedField::PlanetId => {
                            if planet_id__.is_some() {
                                return Err(serde::de::Error::duplicate_field("planetId"));
                            }
                            planet_id__ = map_.next_value()?;
                        }
                        GeneratedField::FacilityId => {
                            if facility_id__.is_some() {
                                return Err(serde::de::Error::duplicate_field("facilityId"));
                            }
                            facility_id__ = map_.next_value()?;
                        }
                        GeneratedField::Facilities => {
                            if facilities__.is_some() {
                                return Err(serde::de::Error::duplicate_field("facilities"));
                            }
                            facilities__ = Some(map_.next_value()?);
                        }
                        GeneratedField::LandableTargetIds => {
                            if landable_target_ids__.is_some() {
                                return Err(serde::de::Error::duplicate_field("landableTargetIds"));
                            }
                            landable_target_ids__ = Some(map_.next_value()?);
                        }
                        GeneratedField::PendingLanding => {
                            if pending_landing__.is_some() {
                                return Err(serde::de::Error::duplicate_field("pendingLanding"));
                            }
                            pending_landing__ = map_.next_value()?;
                        }
                        GeneratedField::__SkipField__ => {
                            let _ = map_.next_value::<serde::de::IgnoredAny>()?;
                        }
                    }
                }
                Ok(RenderLocation {
                    kind: kind__.unwrap_or_default(),
                    system_id: system_id__.unwrap_or_default(),
                    planet_id: planet_id__,
                    facility_id: facility_id__,
                    facilities: facilities__.unwrap_or_default(),
                    landable_target_ids: landable_target_ids__.unwrap_or_default(),
                    pending_landing: pending_landing__,
                })
            }
        }
        deserializer.deserialize_struct("oncraft.render.v2.RenderLocation", FIELDS, GeneratedVisitor)
    }
}
impl serde::Serialize for render_location::Kind {
    #[allow(deprecated)]
    fn serialize<S>(&self, serializer: S) -> std::result::Result<S::Ok, S::Error>
    where
        S: serde::Serializer,
    {
        let variant = match self {
            Self::Space => "SPACE",
            Self::Planet => "PLANET",
            Self::Facility => "FACILITY",
        };
        serializer.serialize_str(variant)
    }
}
impl<'de> serde::Deserialize<'de> for render_location::Kind {
    #[allow(deprecated)]
    fn deserialize<D>(deserializer: D) -> std::result::Result<Self, D::Error>
    where
        D: serde::Deserializer<'de>,
    {
        const FIELDS: &[&str] = &[
            "SPACE",
            "PLANET",
            "FACILITY",
        ];

        struct GeneratedVisitor;

        impl serde::de::Visitor<'_> for GeneratedVisitor {
            type Value = render_location::Kind;

            fn expecting(&self, formatter: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
                write!(formatter, "expected one of: {:?}", &FIELDS)
            }

            fn visit_i64<E>(self, v: i64) -> std::result::Result<Self::Value, E>
            where
                E: serde::de::Error,
            {
                i32::try_from(v)
                    .ok()
                    .and_then(|x| x.try_into().ok())
                    .ok_or_else(|| {
                        serde::de::Error::invalid_value(serde::de::Unexpected::Signed(v), &self)
                    })
            }

            fn visit_u64<E>(self, v: u64) -> std::result::Result<Self::Value, E>
            where
                E: serde::de::Error,
            {
                i32::try_from(v)
                    .ok()
                    .and_then(|x| x.try_into().ok())
                    .ok_or_else(|| {
                        serde::de::Error::invalid_value(serde::de::Unexpected::Unsigned(v), &self)
                    })
            }

            fn visit_str<E>(self, value: &str) -> std::result::Result<Self::Value, E>
            where
                E: serde::de::Error,
            {
                match value {
                    "SPACE" => Ok(render_location::Kind::Space),
                    "PLANET" => Ok(render_location::Kind::Planet),
                    "FACILITY" => Ok(render_location::Kind::Facility),
                    _ => Err(serde::de::Error::unknown_variant(value, FIELDS)),
                }
            }
        }
        deserializer.deserialize_any(GeneratedVisitor)
    }
}
impl serde::Serialize for RenderMarket {
    #[allow(deprecated)]
    fn serialize<S>(&self, serializer: S) -> std::result::Result<S::Ok, S::Error>
    where
        S: serde::Serializer,
    {
        use serde::ser::SerializeStruct;
        let mut len = 0;
        if !self.offers.is_empty() {
            len += 1;
        }
        let mut struct_ser = serializer.serialize_struct("oncraft.render.v2.RenderMarket", len)?;
        if !self.offers.is_empty() {
            struct_ser.serialize_field("offers", &self.offers)?;
        }
        struct_ser.end()
    }
}
impl<'de> serde::Deserialize<'de> for RenderMarket {
    #[allow(deprecated)]
    fn deserialize<D>(deserializer: D) -> std::result::Result<Self, D::Error>
    where
        D: serde::Deserializer<'de>,
    {
        const FIELDS: &[&str] = &[
            "offers",
        ];

        #[allow(clippy::enum_variant_names)]
        enum GeneratedField {
            Offers,
            __SkipField__,
        }
        impl<'de> serde::Deserialize<'de> for GeneratedField {
            fn deserialize<D>(deserializer: D) -> std::result::Result<GeneratedField, D::Error>
            where
                D: serde::Deserializer<'de>,
            {
                struct GeneratedVisitor;

                impl serde::de::Visitor<'_> for GeneratedVisitor {
                    type Value = GeneratedField;

                    fn expecting(&self, formatter: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
                        write!(formatter, "expected one of: {:?}", &FIELDS)
                    }

                    #[allow(unused_variables)]
                    fn visit_str<E>(self, value: &str) -> std::result::Result<GeneratedField, E>
                    where
                        E: serde::de::Error,
                    {
                        match value {
                            "offers" => Ok(GeneratedField::Offers),
                            _ => Ok(GeneratedField::__SkipField__),
                        }
                    }
                }
                deserializer.deserialize_identifier(GeneratedVisitor)
            }
        }
        struct GeneratedVisitor;
        impl<'de> serde::de::Visitor<'de> for GeneratedVisitor {
            type Value = RenderMarket;

            fn expecting(&self, formatter: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
                formatter.write_str("struct oncraft.render.v2.RenderMarket")
            }

            fn visit_map<V>(self, mut map_: V) -> std::result::Result<RenderMarket, V::Error>
                where
                    V: serde::de::MapAccess<'de>,
            {
                let mut offers__ = None;
                while let Some(k) = map_.next_key()? {
                    match k {
                        GeneratedField::Offers => {
                            if offers__.is_some() {
                                return Err(serde::de::Error::duplicate_field("offers"));
                            }
                            offers__ = Some(map_.next_value()?);
                        }
                        GeneratedField::__SkipField__ => {
                            let _ = map_.next_value::<serde::de::IgnoredAny>()?;
                        }
                    }
                }
                Ok(RenderMarket {
                    offers: offers__.unwrap_or_default(),
                })
            }
        }
        deserializer.deserialize_struct("oncraft.render.v2.RenderMarket", FIELDS, GeneratedVisitor)
    }
}
impl serde::Serialize for RenderMarketOffer {
    #[allow(deprecated)]
    fn serialize<S>(&self, serializer: S) -> std::result::Result<S::Ok, S::Error>
    where
        S: serde::Serializer,
    {
        use serde::ser::SerializeStruct;
        let mut len = 0;
        if !self.template_id.is_empty() {
            len += 1;
        }
        if !self.kind.is_empty() {
            len += 1;
        }
        if self.price != 0 {
            len += 1;
        }
        if self.owned_count != 0 {
            len += 1;
        }
        if self.can_buy {
            len += 1;
        }
        if self.stock.is_some() {
            len += 1;
        }
        if self.sell_price != 0 {
            len += 1;
        }
        if !self.sellable_instance_ids.is_empty() {
            len += 1;
        }
        let mut struct_ser = serializer.serialize_struct("oncraft.render.v2.RenderMarketOffer", len)?;
        if !self.template_id.is_empty() {
            struct_ser.serialize_field("templateId", &self.template_id)?;
        }
        if !self.kind.is_empty() {
            struct_ser.serialize_field("kind", &self.kind)?;
        }
        if self.price != 0 {
            #[allow(clippy::needless_borrow)]
            #[allow(clippy::needless_borrows_for_generic_args)]
            struct_ser.serialize_field("price", ToString::to_string(&self.price).as_str())?;
        }
        if self.owned_count != 0 {
            struct_ser.serialize_field("ownedCount", &self.owned_count)?;
        }
        if self.can_buy {
            struct_ser.serialize_field("canBuy", &self.can_buy)?;
        }
        if let Some(v) = self.stock.as_ref() {
            struct_ser.serialize_field("stock", v)?;
        }
        if self.sell_price != 0 {
            #[allow(clippy::needless_borrow)]
            #[allow(clippy::needless_borrows_for_generic_args)]
            struct_ser.serialize_field("sellPrice", ToString::to_string(&self.sell_price).as_str())?;
        }
        if !self.sellable_instance_ids.is_empty() {
            struct_ser.serialize_field("sellableInstanceIds", &self.sellable_instance_ids)?;
        }
        struct_ser.end()
    }
}
impl<'de> serde::Deserialize<'de> for RenderMarketOffer {
    #[allow(deprecated)]
    fn deserialize<D>(deserializer: D) -> std::result::Result<Self, D::Error>
    where
        D: serde::Deserializer<'de>,
    {
        const FIELDS: &[&str] = &[
            "template_id",
            "templateId",
            "kind",
            "price",
            "owned_count",
            "ownedCount",
            "can_buy",
            "canBuy",
            "stock",
            "sell_price",
            "sellPrice",
            "sellable_instance_ids",
            "sellableInstanceIds",
        ];

        #[allow(clippy::enum_variant_names)]
        enum GeneratedField {
            TemplateId,
            Kind,
            Price,
            OwnedCount,
            CanBuy,
            Stock,
            SellPrice,
            SellableInstanceIds,
            __SkipField__,
        }
        impl<'de> serde::Deserialize<'de> for GeneratedField {
            fn deserialize<D>(deserializer: D) -> std::result::Result<GeneratedField, D::Error>
            where
                D: serde::Deserializer<'de>,
            {
                struct GeneratedVisitor;

                impl serde::de::Visitor<'_> for GeneratedVisitor {
                    type Value = GeneratedField;

                    fn expecting(&self, formatter: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
                        write!(formatter, "expected one of: {:?}", &FIELDS)
                    }

                    #[allow(unused_variables)]
                    fn visit_str<E>(self, value: &str) -> std::result::Result<GeneratedField, E>
                    where
                        E: serde::de::Error,
                    {
                        match value {
                            "templateId" | "template_id" => Ok(GeneratedField::TemplateId),
                            "kind" => Ok(GeneratedField::Kind),
                            "price" => Ok(GeneratedField::Price),
                            "ownedCount" | "owned_count" => Ok(GeneratedField::OwnedCount),
                            "canBuy" | "can_buy" => Ok(GeneratedField::CanBuy),
                            "stock" => Ok(GeneratedField::Stock),
                            "sellPrice" | "sell_price" => Ok(GeneratedField::SellPrice),
                            "sellableInstanceIds" | "sellable_instance_ids" => Ok(GeneratedField::SellableInstanceIds),
                            _ => Ok(GeneratedField::__SkipField__),
                        }
                    }
                }
                deserializer.deserialize_identifier(GeneratedVisitor)
            }
        }
        struct GeneratedVisitor;
        impl<'de> serde::de::Visitor<'de> for GeneratedVisitor {
            type Value = RenderMarketOffer;

            fn expecting(&self, formatter: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
                formatter.write_str("struct oncraft.render.v2.RenderMarketOffer")
            }

            fn visit_map<V>(self, mut map_: V) -> std::result::Result<RenderMarketOffer, V::Error>
                where
                    V: serde::de::MapAccess<'de>,
            {
                let mut template_id__ = None;
                let mut kind__ = None;
                let mut price__ = None;
                let mut owned_count__ = None;
                let mut can_buy__ = None;
                let mut stock__ = None;
                let mut sell_price__ = None;
                let mut sellable_instance_ids__ = None;
                while let Some(k) = map_.next_key()? {
                    match k {
                        GeneratedField::TemplateId => {
                            if template_id__.is_some() {
                                return Err(serde::de::Error::duplicate_field("templateId"));
                            }
                            template_id__ = Some(map_.next_value()?);
                        }
                        GeneratedField::Kind => {
                            if kind__.is_some() {
                                return Err(serde::de::Error::duplicate_field("kind"));
                            }
                            kind__ = Some(map_.next_value()?);
                        }
                        GeneratedField::Price => {
                            if price__.is_some() {
                                return Err(serde::de::Error::duplicate_field("price"));
                            }
                            price__ = 
                                Some(map_.next_value::<::pbjson::private::NumberDeserialize<_>>()?.0)
                            ;
                        }
                        GeneratedField::OwnedCount => {
                            if owned_count__.is_some() {
                                return Err(serde::de::Error::duplicate_field("ownedCount"));
                            }
                            owned_count__ = 
                                Some(map_.next_value::<::pbjson::private::NumberDeserialize<_>>()?.0)
                            ;
                        }
                        GeneratedField::CanBuy => {
                            if can_buy__.is_some() {
                                return Err(serde::de::Error::duplicate_field("canBuy"));
                            }
                            can_buy__ = Some(map_.next_value()?);
                        }
                        GeneratedField::Stock => {
                            if stock__.is_some() {
                                return Err(serde::de::Error::duplicate_field("stock"));
                            }
                            stock__ = 
                                map_.next_value::<::std::option::Option<::pbjson::private::NumberDeserialize<_>>>()?.map(|x| x.0)
                            ;
                        }
                        GeneratedField::SellPrice => {
                            if sell_price__.is_some() {
                                return Err(serde::de::Error::duplicate_field("sellPrice"));
                            }
                            sell_price__ = 
                                Some(map_.next_value::<::pbjson::private::NumberDeserialize<_>>()?.0)
                            ;
                        }
                        GeneratedField::SellableInstanceIds => {
                            if sellable_instance_ids__.is_some() {
                                return Err(serde::de::Error::duplicate_field("sellableInstanceIds"));
                            }
                            sellable_instance_ids__ = Some(map_.next_value()?);
                        }
                        GeneratedField::__SkipField__ => {
                            let _ = map_.next_value::<serde::de::IgnoredAny>()?;
                        }
                    }
                }
                Ok(RenderMarketOffer {
                    template_id: template_id__.unwrap_or_default(),
                    kind: kind__.unwrap_or_default(),
                    price: price__.unwrap_or_default(),
                    owned_count: owned_count__.unwrap_or_default(),
                    can_buy: can_buy__.unwrap_or_default(),
                    stock: stock__,
                    sell_price: sell_price__.unwrap_or_default(),
                    sellable_instance_ids: sellable_instance_ids__.unwrap_or_default(),
                })
            }
        }
        deserializer.deserialize_struct("oncraft.render.v2.RenderMarketOffer", FIELDS, GeneratedVisitor)
    }
}
impl serde::Serialize for RenderMessageType {
    #[allow(deprecated)]
    fn serialize<S>(&self, serializer: S) -> std::result::Result<S::Ok, S::Error>
    where
        S: serde::Serializer,
    {
        let variant = match self {
            Self::Snapshot => "SNAPSHOT",
            Self::Command => "COMMAND",
            Self::CommandAck => "COMMAND_ACK",
            Self::ProtocolError => "PROTOCOL_ERROR",
            Self::SnapshotDelta => "SNAPSHOT_DELTA",
        };
        serializer.serialize_str(variant)
    }
}
impl<'de> serde::Deserialize<'de> for RenderMessageType {
    #[allow(deprecated)]
    fn deserialize<D>(deserializer: D) -> std::result::Result<Self, D::Error>
    where
        D: serde::Deserializer<'de>,
    {
        const FIELDS: &[&str] = &[
            "SNAPSHOT",
            "COMMAND",
            "COMMAND_ACK",
            "PROTOCOL_ERROR",
            "SNAPSHOT_DELTA",
        ];

        struct GeneratedVisitor;

        impl serde::de::Visitor<'_> for GeneratedVisitor {
            type Value = RenderMessageType;

            fn expecting(&self, formatter: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
                write!(formatter, "expected one of: {:?}", &FIELDS)
            }

            fn visit_i64<E>(self, v: i64) -> std::result::Result<Self::Value, E>
            where
                E: serde::de::Error,
            {
                i32::try_from(v)
                    .ok()
                    .and_then(|x| x.try_into().ok())
                    .ok_or_else(|| {
                        serde::de::Error::invalid_value(serde::de::Unexpected::Signed(v), &self)
                    })
            }

            fn visit_u64<E>(self, v: u64) -> std::result::Result<Self::Value, E>
            where
                E: serde::de::Error,
            {
                i32::try_from(v)
                    .ok()
                    .and_then(|x| x.try_into().ok())
                    .ok_or_else(|| {
                        serde::de::Error::invalid_value(serde::de::Unexpected::Unsigned(v), &self)
                    })
            }

            fn visit_str<E>(self, value: &str) -> std::result::Result<Self::Value, E>
            where
                E: serde::de::Error,
            {
                match value {
                    "SNAPSHOT" => Ok(RenderMessageType::Snapshot),
                    "COMMAND" => Ok(RenderMessageType::Command),
                    "COMMAND_ACK" => Ok(RenderMessageType::CommandAck),
                    "PROTOCOL_ERROR" => Ok(RenderMessageType::ProtocolError),
                    "SNAPSHOT_DELTA" => Ok(RenderMessageType::SnapshotDelta),
                    _ => Err(serde::de::Error::unknown_variant(value, FIELDS)),
                }
            }
        }
        deserializer.deserialize_any(GeneratedVisitor)
    }
}
impl serde::Serialize for RenderModelInstance {
    #[allow(deprecated)]
    fn serialize<S>(&self, serializer: S) -> std::result::Result<S::Ok, S::Error>
    where
        S: serde::Serializer,
    {
        use serde::ser::SerializeStruct;
        let mut len = 0;
        if !self.id.is_empty() {
            len += 1;
        }
        if !self.model_id.is_empty() {
            len += 1;
        }
        if self.position.is_some() {
            len += 1;
        }
        if self.rotation.is_some() {
            len += 1;
        }
        if self.scale.is_some() {
            len += 1;
        }
        if self.tint.is_some() {
            len += 1;
        }
        if self.emissive.is_some() {
            len += 1;
        }
        if self.layer.is_some() {
            len += 1;
        }
        if self.clip.is_some() {
            len += 1;
        }
        if self.clip_time.is_some() {
            len += 1;
        }
        if self.next_clip.is_some() {
            len += 1;
        }
        if self.next_clip_time.is_some() {
            len += 1;
        }
        if self.blend_weight.is_some() {
            len += 1;
        }
        if !self.attachments.is_empty() {
            len += 1;
        }
        if self.shader_material_id.is_some() {
            len += 1;
        }
        let mut struct_ser = serializer.serialize_struct("oncraft.render.v2.RenderModelInstance", len)?;
        if !self.id.is_empty() {
            struct_ser.serialize_field("id", &self.id)?;
        }
        if !self.model_id.is_empty() {
            struct_ser.serialize_field("modelId", &self.model_id)?;
        }
        if let Some(v) = self.position.as_ref() {
            struct_ser.serialize_field("position", v)?;
        }
        if let Some(v) = self.rotation.as_ref() {
            struct_ser.serialize_field("rotation", v)?;
        }
        if let Some(v) = self.scale.as_ref() {
            struct_ser.serialize_field("scale", v)?;
        }
        if let Some(v) = self.tint.as_ref() {
            struct_ser.serialize_field("tint", v)?;
        }
        if let Some(v) = self.emissive.as_ref() {
            struct_ser.serialize_field("emissive", v)?;
        }
        if let Some(v) = self.layer.as_ref() {
            struct_ser.serialize_field("layer", v)?;
        }
        if let Some(v) = self.clip.as_ref() {
            struct_ser.serialize_field("clip", v)?;
        }
        if let Some(v) = self.clip_time.as_ref() {
            struct_ser.serialize_field("clipTime", v)?;
        }
        if let Some(v) = self.next_clip.as_ref() {
            struct_ser.serialize_field("nextClip", v)?;
        }
        if let Some(v) = self.next_clip_time.as_ref() {
            struct_ser.serialize_field("nextClipTime", v)?;
        }
        if let Some(v) = self.blend_weight.as_ref() {
            struct_ser.serialize_field("blendWeight", v)?;
        }
        if !self.attachments.is_empty() {
            struct_ser.serialize_field("attachments", &self.attachments)?;
        }
        if let Some(v) = self.shader_material_id.as_ref() {
            struct_ser.serialize_field("shaderMaterialId", v)?;
        }
        struct_ser.end()
    }
}
impl<'de> serde::Deserialize<'de> for RenderModelInstance {
    #[allow(deprecated)]
    fn deserialize<D>(deserializer: D) -> std::result::Result<Self, D::Error>
    where
        D: serde::Deserializer<'de>,
    {
        const FIELDS: &[&str] = &[
            "id",
            "model_id",
            "modelId",
            "position",
            "rotation",
            "scale",
            "tint",
            "emissive",
            "layer",
            "clip",
            "clip_time",
            "clipTime",
            "next_clip",
            "nextClip",
            "next_clip_time",
            "nextClipTime",
            "blend_weight",
            "blendWeight",
            "attachments",
            "shader_material_id",
            "shaderMaterialId",
        ];

        #[allow(clippy::enum_variant_names)]
        enum GeneratedField {
            Id,
            ModelId,
            Position,
            Rotation,
            Scale,
            Tint,
            Emissive,
            Layer,
            Clip,
            ClipTime,
            NextClip,
            NextClipTime,
            BlendWeight,
            Attachments,
            ShaderMaterialId,
            __SkipField__,
        }
        impl<'de> serde::Deserialize<'de> for GeneratedField {
            fn deserialize<D>(deserializer: D) -> std::result::Result<GeneratedField, D::Error>
            where
                D: serde::Deserializer<'de>,
            {
                struct GeneratedVisitor;

                impl serde::de::Visitor<'_> for GeneratedVisitor {
                    type Value = GeneratedField;

                    fn expecting(&self, formatter: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
                        write!(formatter, "expected one of: {:?}", &FIELDS)
                    }

                    #[allow(unused_variables)]
                    fn visit_str<E>(self, value: &str) -> std::result::Result<GeneratedField, E>
                    where
                        E: serde::de::Error,
                    {
                        match value {
                            "id" => Ok(GeneratedField::Id),
                            "modelId" | "model_id" => Ok(GeneratedField::ModelId),
                            "position" => Ok(GeneratedField::Position),
                            "rotation" => Ok(GeneratedField::Rotation),
                            "scale" => Ok(GeneratedField::Scale),
                            "tint" => Ok(GeneratedField::Tint),
                            "emissive" => Ok(GeneratedField::Emissive),
                            "layer" => Ok(GeneratedField::Layer),
                            "clip" => Ok(GeneratedField::Clip),
                            "clipTime" | "clip_time" => Ok(GeneratedField::ClipTime),
                            "nextClip" | "next_clip" => Ok(GeneratedField::NextClip),
                            "nextClipTime" | "next_clip_time" => Ok(GeneratedField::NextClipTime),
                            "blendWeight" | "blend_weight" => Ok(GeneratedField::BlendWeight),
                            "attachments" => Ok(GeneratedField::Attachments),
                            "shaderMaterialId" | "shader_material_id" => Ok(GeneratedField::ShaderMaterialId),
                            _ => Ok(GeneratedField::__SkipField__),
                        }
                    }
                }
                deserializer.deserialize_identifier(GeneratedVisitor)
            }
        }
        struct GeneratedVisitor;
        impl<'de> serde::de::Visitor<'de> for GeneratedVisitor {
            type Value = RenderModelInstance;

            fn expecting(&self, formatter: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
                formatter.write_str("struct oncraft.render.v2.RenderModelInstance")
            }

            fn visit_map<V>(self, mut map_: V) -> std::result::Result<RenderModelInstance, V::Error>
                where
                    V: serde::de::MapAccess<'de>,
            {
                let mut id__ = None;
                let mut model_id__ = None;
                let mut position__ = None;
                let mut rotation__ = None;
                let mut scale__ = None;
                let mut tint__ = None;
                let mut emissive__ = None;
                let mut layer__ = None;
                let mut clip__ = None;
                let mut clip_time__ = None;
                let mut next_clip__ = None;
                let mut next_clip_time__ = None;
                let mut blend_weight__ = None;
                let mut attachments__ = None;
                let mut shader_material_id__ = None;
                while let Some(k) = map_.next_key()? {
                    match k {
                        GeneratedField::Id => {
                            if id__.is_some() {
                                return Err(serde::de::Error::duplicate_field("id"));
                            }
                            id__ = Some(map_.next_value()?);
                        }
                        GeneratedField::ModelId => {
                            if model_id__.is_some() {
                                return Err(serde::de::Error::duplicate_field("modelId"));
                            }
                            model_id__ = Some(map_.next_value()?);
                        }
                        GeneratedField::Position => {
                            if position__.is_some() {
                                return Err(serde::de::Error::duplicate_field("position"));
                            }
                            position__ = map_.next_value()?;
                        }
                        GeneratedField::Rotation => {
                            if rotation__.is_some() {
                                return Err(serde::de::Error::duplicate_field("rotation"));
                            }
                            rotation__ = map_.next_value()?;
                        }
                        GeneratedField::Scale => {
                            if scale__.is_some() {
                                return Err(serde::de::Error::duplicate_field("scale"));
                            }
                            scale__ = map_.next_value()?;
                        }
                        GeneratedField::Tint => {
                            if tint__.is_some() {
                                return Err(serde::de::Error::duplicate_field("tint"));
                            }
                            tint__ = map_.next_value()?;
                        }
                        GeneratedField::Emissive => {
                            if emissive__.is_some() {
                                return Err(serde::de::Error::duplicate_field("emissive"));
                            }
                            emissive__ = map_.next_value()?;
                        }
                        GeneratedField::Layer => {
                            if layer__.is_some() {
                                return Err(serde::de::Error::duplicate_field("layer"));
                            }
                            layer__ = map_.next_value()?;
                        }
                        GeneratedField::Clip => {
                            if clip__.is_some() {
                                return Err(serde::de::Error::duplicate_field("clip"));
                            }
                            clip__ = map_.next_value()?;
                        }
                        GeneratedField::ClipTime => {
                            if clip_time__.is_some() {
                                return Err(serde::de::Error::duplicate_field("clipTime"));
                            }
                            clip_time__ = 
                                map_.next_value::<::std::option::Option<::pbjson::private::NumberDeserialize<_>>>()?.map(|x| x.0)
                            ;
                        }
                        GeneratedField::NextClip => {
                            if next_clip__.is_some() {
                                return Err(serde::de::Error::duplicate_field("nextClip"));
                            }
                            next_clip__ = map_.next_value()?;
                        }
                        GeneratedField::NextClipTime => {
                            if next_clip_time__.is_some() {
                                return Err(serde::de::Error::duplicate_field("nextClipTime"));
                            }
                            next_clip_time__ = 
                                map_.next_value::<::std::option::Option<::pbjson::private::NumberDeserialize<_>>>()?.map(|x| x.0)
                            ;
                        }
                        GeneratedField::BlendWeight => {
                            if blend_weight__.is_some() {
                                return Err(serde::de::Error::duplicate_field("blendWeight"));
                            }
                            blend_weight__ = 
                                map_.next_value::<::std::option::Option<::pbjson::private::NumberDeserialize<_>>>()?.map(|x| x.0)
                            ;
                        }
                        GeneratedField::Attachments => {
                            if attachments__.is_some() {
                                return Err(serde::de::Error::duplicate_field("attachments"));
                            }
                            attachments__ = Some(map_.next_value()?);
                        }
                        GeneratedField::ShaderMaterialId => {
                            if shader_material_id__.is_some() {
                                return Err(serde::de::Error::duplicate_field("shaderMaterialId"));
                            }
                            shader_material_id__ = map_.next_value()?;
                        }
                        GeneratedField::__SkipField__ => {
                            let _ = map_.next_value::<serde::de::IgnoredAny>()?;
                        }
                    }
                }
                Ok(RenderModelInstance {
                    id: id__.unwrap_or_default(),
                    model_id: model_id__.unwrap_or_default(),
                    position: position__,
                    rotation: rotation__,
                    scale: scale__,
                    tint: tint__,
                    emissive: emissive__,
                    layer: layer__,
                    clip: clip__,
                    clip_time: clip_time__,
                    next_clip: next_clip__,
                    next_clip_time: next_clip_time__,
                    blend_weight: blend_weight__,
                    attachments: attachments__.unwrap_or_default(),
                    shader_material_id: shader_material_id__,
                })
            }
        }
        deserializer.deserialize_struct("oncraft.render.v2.RenderModelInstance", FIELDS, GeneratedVisitor)
    }
}
impl serde::Serialize for RenderModuleState {
    #[allow(deprecated)]
    fn serialize<S>(&self, serializer: S) -> std::result::Result<S::Ok, S::Error>
    where
        S: serde::Serializer,
    {
        use serde::ser::SerializeStruct;
        let mut len = 0;
        if self.slot_index != 0 {
            len += 1;
        }
        if !self.module_id.is_empty() {
            len += 1;
        }
        if self.enabled {
            len += 1;
        }
        if self.energy_allocation != 0 {
            len += 1;
        }
        if self.broken {
            len += 1;
        }
        let mut struct_ser = serializer.serialize_struct("oncraft.render.v2.RenderModuleState", len)?;
        if self.slot_index != 0 {
            struct_ser.serialize_field("slotIndex", &self.slot_index)?;
        }
        if !self.module_id.is_empty() {
            struct_ser.serialize_field("moduleId", &self.module_id)?;
        }
        if self.enabled {
            struct_ser.serialize_field("enabled", &self.enabled)?;
        }
        if self.energy_allocation != 0 {
            struct_ser.serialize_field("energyAllocation", &self.energy_allocation)?;
        }
        if self.broken {
            struct_ser.serialize_field("broken", &self.broken)?;
        }
        struct_ser.end()
    }
}
impl<'de> serde::Deserialize<'de> for RenderModuleState {
    #[allow(deprecated)]
    fn deserialize<D>(deserializer: D) -> std::result::Result<Self, D::Error>
    where
        D: serde::Deserializer<'de>,
    {
        const FIELDS: &[&str] = &[
            "slot_index",
            "slotIndex",
            "module_id",
            "moduleId",
            "enabled",
            "energy_allocation",
            "energyAllocation",
            "broken",
        ];

        #[allow(clippy::enum_variant_names)]
        enum GeneratedField {
            SlotIndex,
            ModuleId,
            Enabled,
            EnergyAllocation,
            Broken,
            __SkipField__,
        }
        impl<'de> serde::Deserialize<'de> for GeneratedField {
            fn deserialize<D>(deserializer: D) -> std::result::Result<GeneratedField, D::Error>
            where
                D: serde::Deserializer<'de>,
            {
                struct GeneratedVisitor;

                impl serde::de::Visitor<'_> for GeneratedVisitor {
                    type Value = GeneratedField;

                    fn expecting(&self, formatter: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
                        write!(formatter, "expected one of: {:?}", &FIELDS)
                    }

                    #[allow(unused_variables)]
                    fn visit_str<E>(self, value: &str) -> std::result::Result<GeneratedField, E>
                    where
                        E: serde::de::Error,
                    {
                        match value {
                            "slotIndex" | "slot_index" => Ok(GeneratedField::SlotIndex),
                            "moduleId" | "module_id" => Ok(GeneratedField::ModuleId),
                            "enabled" => Ok(GeneratedField::Enabled),
                            "energyAllocation" | "energy_allocation" => Ok(GeneratedField::EnergyAllocation),
                            "broken" => Ok(GeneratedField::Broken),
                            _ => Ok(GeneratedField::__SkipField__),
                        }
                    }
                }
                deserializer.deserialize_identifier(GeneratedVisitor)
            }
        }
        struct GeneratedVisitor;
        impl<'de> serde::de::Visitor<'de> for GeneratedVisitor {
            type Value = RenderModuleState;

            fn expecting(&self, formatter: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
                formatter.write_str("struct oncraft.render.v2.RenderModuleState")
            }

            fn visit_map<V>(self, mut map_: V) -> std::result::Result<RenderModuleState, V::Error>
                where
                    V: serde::de::MapAccess<'de>,
            {
                let mut slot_index__ = None;
                let mut module_id__ = None;
                let mut enabled__ = None;
                let mut energy_allocation__ = None;
                let mut broken__ = None;
                while let Some(k) = map_.next_key()? {
                    match k {
                        GeneratedField::SlotIndex => {
                            if slot_index__.is_some() {
                                return Err(serde::de::Error::duplicate_field("slotIndex"));
                            }
                            slot_index__ = 
                                Some(map_.next_value::<::pbjson::private::NumberDeserialize<_>>()?.0)
                            ;
                        }
                        GeneratedField::ModuleId => {
                            if module_id__.is_some() {
                                return Err(serde::de::Error::duplicate_field("moduleId"));
                            }
                            module_id__ = Some(map_.next_value()?);
                        }
                        GeneratedField::Enabled => {
                            if enabled__.is_some() {
                                return Err(serde::de::Error::duplicate_field("enabled"));
                            }
                            enabled__ = Some(map_.next_value()?);
                        }
                        GeneratedField::EnergyAllocation => {
                            if energy_allocation__.is_some() {
                                return Err(serde::de::Error::duplicate_field("energyAllocation"));
                            }
                            energy_allocation__ = 
                                Some(map_.next_value::<::pbjson::private::NumberDeserialize<_>>()?.0)
                            ;
                        }
                        GeneratedField::Broken => {
                            if broken__.is_some() {
                                return Err(serde::de::Error::duplicate_field("broken"));
                            }
                            broken__ = Some(map_.next_value()?);
                        }
                        GeneratedField::__SkipField__ => {
                            let _ = map_.next_value::<serde::de::IgnoredAny>()?;
                        }
                    }
                }
                Ok(RenderModuleState {
                    slot_index: slot_index__.unwrap_or_default(),
                    module_id: module_id__.unwrap_or_default(),
                    enabled: enabled__.unwrap_or_default(),
                    energy_allocation: energy_allocation__.unwrap_or_default(),
                    broken: broken__.unwrap_or_default(),
                })
            }
        }
        deserializer.deserialize_struct("oncraft.render.v2.RenderModuleState", FIELDS, GeneratedVisitor)
    }
}
impl serde::Serialize for RenderOrigin {
    #[allow(deprecated)]
    fn serialize<S>(&self, serializer: S) -> std::result::Result<S::Ok, S::Error>
    where
        S: serde::Serializer,
    {
        use serde::ser::SerializeStruct;
        let mut len = 0;
        if self.x != 0. {
            len += 1;
        }
        if self.y != 0. {
            len += 1;
        }
        if self.z != 0. {
            len += 1;
        }
        let mut struct_ser = serializer.serialize_struct("oncraft.render.v2.RenderOrigin", len)?;
        if self.x != 0. {
            struct_ser.serialize_field("x", &self.x)?;
        }
        if self.y != 0. {
            struct_ser.serialize_field("y", &self.y)?;
        }
        if self.z != 0. {
            struct_ser.serialize_field("z", &self.z)?;
        }
        struct_ser.end()
    }
}
impl<'de> serde::Deserialize<'de> for RenderOrigin {
    #[allow(deprecated)]
    fn deserialize<D>(deserializer: D) -> std::result::Result<Self, D::Error>
    where
        D: serde::Deserializer<'de>,
    {
        const FIELDS: &[&str] = &[
            "x",
            "y",
            "z",
        ];

        #[allow(clippy::enum_variant_names)]
        enum GeneratedField {
            X,
            Y,
            Z,
            __SkipField__,
        }
        impl<'de> serde::Deserialize<'de> for GeneratedField {
            fn deserialize<D>(deserializer: D) -> std::result::Result<GeneratedField, D::Error>
            where
                D: serde::Deserializer<'de>,
            {
                struct GeneratedVisitor;

                impl serde::de::Visitor<'_> for GeneratedVisitor {
                    type Value = GeneratedField;

                    fn expecting(&self, formatter: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
                        write!(formatter, "expected one of: {:?}", &FIELDS)
                    }

                    #[allow(unused_variables)]
                    fn visit_str<E>(self, value: &str) -> std::result::Result<GeneratedField, E>
                    where
                        E: serde::de::Error,
                    {
                        match value {
                            "x" => Ok(GeneratedField::X),
                            "y" => Ok(GeneratedField::Y),
                            "z" => Ok(GeneratedField::Z),
                            _ => Ok(GeneratedField::__SkipField__),
                        }
                    }
                }
                deserializer.deserialize_identifier(GeneratedVisitor)
            }
        }
        struct GeneratedVisitor;
        impl<'de> serde::de::Visitor<'de> for GeneratedVisitor {
            type Value = RenderOrigin;

            fn expecting(&self, formatter: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
                formatter.write_str("struct oncraft.render.v2.RenderOrigin")
            }

            fn visit_map<V>(self, mut map_: V) -> std::result::Result<RenderOrigin, V::Error>
                where
                    V: serde::de::MapAccess<'de>,
            {
                let mut x__ = None;
                let mut y__ = None;
                let mut z__ = None;
                while let Some(k) = map_.next_key()? {
                    match k {
                        GeneratedField::X => {
                            if x__.is_some() {
                                return Err(serde::de::Error::duplicate_field("x"));
                            }
                            x__ = 
                                Some(map_.next_value::<::pbjson::private::NumberDeserialize<_>>()?.0)
                            ;
                        }
                        GeneratedField::Y => {
                            if y__.is_some() {
                                return Err(serde::de::Error::duplicate_field("y"));
                            }
                            y__ = 
                                Some(map_.next_value::<::pbjson::private::NumberDeserialize<_>>()?.0)
                            ;
                        }
                        GeneratedField::Z => {
                            if z__.is_some() {
                                return Err(serde::de::Error::duplicate_field("z"));
                            }
                            z__ = 
                                Some(map_.next_value::<::pbjson::private::NumberDeserialize<_>>()?.0)
                            ;
                        }
                        GeneratedField::__SkipField__ => {
                            let _ = map_.next_value::<serde::de::IgnoredAny>()?;
                        }
                    }
                }
                Ok(RenderOrigin {
                    x: x__.unwrap_or_default(),
                    y: y__.unwrap_or_default(),
                    z: z__.unwrap_or_default(),
                })
            }
        }
        deserializer.deserialize_struct("oncraft.render.v2.RenderOrigin", FIELDS, GeneratedVisitor)
    }
}
impl serde::Serialize for RenderParticleEmitter {
    #[allow(deprecated)]
    fn serialize<S>(&self, serializer: S) -> std::result::Result<S::Ok, S::Error>
    where
        S: serde::Serializer,
    {
        use serde::ser::SerializeStruct;
        let mut len = 0;
        if !self.id.is_empty() {
            len += 1;
        }
        if !self.preset_id.is_empty() {
            len += 1;
        }
        if self.seed != 0 {
            len += 1;
        }
        if self.age_seconds != 0. {
            len += 1;
        }
        if self.position.is_some() {
            len += 1;
        }
        if self.rotation.is_some() {
            len += 1;
        }
        if self.attach_id.is_some() {
            len += 1;
        }
        if self.attach_bone.is_some() {
            len += 1;
        }
        if self.scale.is_some() {
            len += 1;
        }
        if self.tint.is_some() {
            len += 1;
        }
        let mut struct_ser = serializer.serialize_struct("oncraft.render.v2.RenderParticleEmitter", len)?;
        if !self.id.is_empty() {
            struct_ser.serialize_field("id", &self.id)?;
        }
        if !self.preset_id.is_empty() {
            struct_ser.serialize_field("presetId", &self.preset_id)?;
        }
        if self.seed != 0 {
            #[allow(clippy::needless_borrow)]
            #[allow(clippy::needless_borrows_for_generic_args)]
            struct_ser.serialize_field("seed", ToString::to_string(&self.seed).as_str())?;
        }
        if self.age_seconds != 0. {
            struct_ser.serialize_field("ageSeconds", &self.age_seconds)?;
        }
        if let Some(v) = self.position.as_ref() {
            struct_ser.serialize_field("position", v)?;
        }
        if let Some(v) = self.rotation.as_ref() {
            struct_ser.serialize_field("rotation", v)?;
        }
        if let Some(v) = self.attach_id.as_ref() {
            struct_ser.serialize_field("attachId", v)?;
        }
        if let Some(v) = self.attach_bone.as_ref() {
            struct_ser.serialize_field("attachBone", v)?;
        }
        if let Some(v) = self.scale.as_ref() {
            struct_ser.serialize_field("scale", v)?;
        }
        if let Some(v) = self.tint.as_ref() {
            struct_ser.serialize_field("tint", v)?;
        }
        struct_ser.end()
    }
}
impl<'de> serde::Deserialize<'de> for RenderParticleEmitter {
    #[allow(deprecated)]
    fn deserialize<D>(deserializer: D) -> std::result::Result<Self, D::Error>
    where
        D: serde::Deserializer<'de>,
    {
        const FIELDS: &[&str] = &[
            "id",
            "preset_id",
            "presetId",
            "seed",
            "age_seconds",
            "ageSeconds",
            "position",
            "rotation",
            "attach_id",
            "attachId",
            "attach_bone",
            "attachBone",
            "scale",
            "tint",
        ];

        #[allow(clippy::enum_variant_names)]
        enum GeneratedField {
            Id,
            PresetId,
            Seed,
            AgeSeconds,
            Position,
            Rotation,
            AttachId,
            AttachBone,
            Scale,
            Tint,
            __SkipField__,
        }
        impl<'de> serde::Deserialize<'de> for GeneratedField {
            fn deserialize<D>(deserializer: D) -> std::result::Result<GeneratedField, D::Error>
            where
                D: serde::Deserializer<'de>,
            {
                struct GeneratedVisitor;

                impl serde::de::Visitor<'_> for GeneratedVisitor {
                    type Value = GeneratedField;

                    fn expecting(&self, formatter: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
                        write!(formatter, "expected one of: {:?}", &FIELDS)
                    }

                    #[allow(unused_variables)]
                    fn visit_str<E>(self, value: &str) -> std::result::Result<GeneratedField, E>
                    where
                        E: serde::de::Error,
                    {
                        match value {
                            "id" => Ok(GeneratedField::Id),
                            "presetId" | "preset_id" => Ok(GeneratedField::PresetId),
                            "seed" => Ok(GeneratedField::Seed),
                            "ageSeconds" | "age_seconds" => Ok(GeneratedField::AgeSeconds),
                            "position" => Ok(GeneratedField::Position),
                            "rotation" => Ok(GeneratedField::Rotation),
                            "attachId" | "attach_id" => Ok(GeneratedField::AttachId),
                            "attachBone" | "attach_bone" => Ok(GeneratedField::AttachBone),
                            "scale" => Ok(GeneratedField::Scale),
                            "tint" => Ok(GeneratedField::Tint),
                            _ => Ok(GeneratedField::__SkipField__),
                        }
                    }
                }
                deserializer.deserialize_identifier(GeneratedVisitor)
            }
        }
        struct GeneratedVisitor;
        impl<'de> serde::de::Visitor<'de> for GeneratedVisitor {
            type Value = RenderParticleEmitter;

            fn expecting(&self, formatter: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
                formatter.write_str("struct oncraft.render.v2.RenderParticleEmitter")
            }

            fn visit_map<V>(self, mut map_: V) -> std::result::Result<RenderParticleEmitter, V::Error>
                where
                    V: serde::de::MapAccess<'de>,
            {
                let mut id__ = None;
                let mut preset_id__ = None;
                let mut seed__ = None;
                let mut age_seconds__ = None;
                let mut position__ = None;
                let mut rotation__ = None;
                let mut attach_id__ = None;
                let mut attach_bone__ = None;
                let mut scale__ = None;
                let mut tint__ = None;
                while let Some(k) = map_.next_key()? {
                    match k {
                        GeneratedField::Id => {
                            if id__.is_some() {
                                return Err(serde::de::Error::duplicate_field("id"));
                            }
                            id__ = Some(map_.next_value()?);
                        }
                        GeneratedField::PresetId => {
                            if preset_id__.is_some() {
                                return Err(serde::de::Error::duplicate_field("presetId"));
                            }
                            preset_id__ = Some(map_.next_value()?);
                        }
                        GeneratedField::Seed => {
                            if seed__.is_some() {
                                return Err(serde::de::Error::duplicate_field("seed"));
                            }
                            seed__ = 
                                Some(map_.next_value::<::pbjson::private::NumberDeserialize<_>>()?.0)
                            ;
                        }
                        GeneratedField::AgeSeconds => {
                            if age_seconds__.is_some() {
                                return Err(serde::de::Error::duplicate_field("ageSeconds"));
                            }
                            age_seconds__ = 
                                Some(map_.next_value::<::pbjson::private::NumberDeserialize<_>>()?.0)
                            ;
                        }
                        GeneratedField::Position => {
                            if position__.is_some() {
                                return Err(serde::de::Error::duplicate_field("position"));
                            }
                            position__ = map_.next_value()?;
                        }
                        GeneratedField::Rotation => {
                            if rotation__.is_some() {
                                return Err(serde::de::Error::duplicate_field("rotation"));
                            }
                            rotation__ = map_.next_value()?;
                        }
                        GeneratedField::AttachId => {
                            if attach_id__.is_some() {
                                return Err(serde::de::Error::duplicate_field("attachId"));
                            }
                            attach_id__ = map_.next_value()?;
                        }
                        GeneratedField::AttachBone => {
                            if attach_bone__.is_some() {
                                return Err(serde::de::Error::duplicate_field("attachBone"));
                            }
                            attach_bone__ = map_.next_value()?;
                        }
                        GeneratedField::Scale => {
                            if scale__.is_some() {
                                return Err(serde::de::Error::duplicate_field("scale"));
                            }
                            scale__ = 
                                map_.next_value::<::std::option::Option<::pbjson::private::NumberDeserialize<_>>>()?.map(|x| x.0)
                            ;
                        }
                        GeneratedField::Tint => {
                            if tint__.is_some() {
                                return Err(serde::de::Error::duplicate_field("tint"));
                            }
                            tint__ = map_.next_value()?;
                        }
                        GeneratedField::__SkipField__ => {
                            let _ = map_.next_value::<serde::de::IgnoredAny>()?;
                        }
                    }
                }
                Ok(RenderParticleEmitter {
                    id: id__.unwrap_or_default(),
                    preset_id: preset_id__.unwrap_or_default(),
                    seed: seed__.unwrap_or_default(),
                    age_seconds: age_seconds__.unwrap_or_default(),
                    position: position__,
                    rotation: rotation__,
                    attach_id: attach_id__,
                    attach_bone: attach_bone__,
                    scale: scale__,
                    tint: tint__,
                })
            }
        }
        deserializer.deserialize_struct("oncraft.render.v2.RenderParticleEmitter", FIELDS, GeneratedVisitor)
    }
}
impl serde::Serialize for RenderPlayer {
    #[allow(deprecated)]
    fn serialize<S>(&self, serializer: S) -> std::result::Result<S::Ok, S::Error>
    where
        S: serde::Serializer,
    {
        use serde::ser::SerializeStruct;
        let mut len = 0;
        if !self.player_id.is_empty() {
            len += 1;
        }
        if !self.name.is_empty() {
            len += 1;
        }
        if !self.reputation.is_empty() {
            len += 1;
        }
        let mut struct_ser = serializer.serialize_struct("oncraft.render.v2.RenderPlayer", len)?;
        if !self.player_id.is_empty() {
            struct_ser.serialize_field("playerId", &self.player_id)?;
        }
        if !self.name.is_empty() {
            struct_ser.serialize_field("name", &self.name)?;
        }
        if !self.reputation.is_empty() {
            struct_ser.serialize_field("reputation", &self.reputation)?;
        }
        struct_ser.end()
    }
}
impl<'de> serde::Deserialize<'de> for RenderPlayer {
    #[allow(deprecated)]
    fn deserialize<D>(deserializer: D) -> std::result::Result<Self, D::Error>
    where
        D: serde::Deserializer<'de>,
    {
        const FIELDS: &[&str] = &[
            "player_id",
            "playerId",
            "name",
            "reputation",
        ];

        #[allow(clippy::enum_variant_names)]
        enum GeneratedField {
            PlayerId,
            Name,
            Reputation,
            __SkipField__,
        }
        impl<'de> serde::Deserialize<'de> for GeneratedField {
            fn deserialize<D>(deserializer: D) -> std::result::Result<GeneratedField, D::Error>
            where
                D: serde::Deserializer<'de>,
            {
                struct GeneratedVisitor;

                impl serde::de::Visitor<'_> for GeneratedVisitor {
                    type Value = GeneratedField;

                    fn expecting(&self, formatter: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
                        write!(formatter, "expected one of: {:?}", &FIELDS)
                    }

                    #[allow(unused_variables)]
                    fn visit_str<E>(self, value: &str) -> std::result::Result<GeneratedField, E>
                    where
                        E: serde::de::Error,
                    {
                        match value {
                            "playerId" | "player_id" => Ok(GeneratedField::PlayerId),
                            "name" => Ok(GeneratedField::Name),
                            "reputation" => Ok(GeneratedField::Reputation),
                            _ => Ok(GeneratedField::__SkipField__),
                        }
                    }
                }
                deserializer.deserialize_identifier(GeneratedVisitor)
            }
        }
        struct GeneratedVisitor;
        impl<'de> serde::de::Visitor<'de> for GeneratedVisitor {
            type Value = RenderPlayer;

            fn expecting(&self, formatter: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
                formatter.write_str("struct oncraft.render.v2.RenderPlayer")
            }

            fn visit_map<V>(self, mut map_: V) -> std::result::Result<RenderPlayer, V::Error>
                where
                    V: serde::de::MapAccess<'de>,
            {
                let mut player_id__ = None;
                let mut name__ = None;
                let mut reputation__ = None;
                while let Some(k) = map_.next_key()? {
                    match k {
                        GeneratedField::PlayerId => {
                            if player_id__.is_some() {
                                return Err(serde::de::Error::duplicate_field("playerId"));
                            }
                            player_id__ = Some(map_.next_value()?);
                        }
                        GeneratedField::Name => {
                            if name__.is_some() {
                                return Err(serde::de::Error::duplicate_field("name"));
                            }
                            name__ = Some(map_.next_value()?);
                        }
                        GeneratedField::Reputation => {
                            if reputation__.is_some() {
                                return Err(serde::de::Error::duplicate_field("reputation"));
                            }
                            reputation__ = Some(
                                map_.next_value::<std::collections::HashMap<_, ::pbjson::private::NumberDeserialize<i32>>>()?
                                    .into_iter().map(|(k,v)| (k, v.0)).collect()
                            );
                        }
                        GeneratedField::__SkipField__ => {
                            let _ = map_.next_value::<serde::de::IgnoredAny>()?;
                        }
                    }
                }
                Ok(RenderPlayer {
                    player_id: player_id__.unwrap_or_default(),
                    name: name__.unwrap_or_default(),
                    reputation: reputation__.unwrap_or_default(),
                })
            }
        }
        deserializer.deserialize_struct("oncraft.render.v2.RenderPlayer", FIELDS, GeneratedVisitor)
    }
}
impl serde::Serialize for RenderPoint {
    #[allow(deprecated)]
    fn serialize<S>(&self, serializer: S) -> std::result::Result<S::Ok, S::Error>
    where
        S: serde::Serializer,
    {
        use serde::ser::SerializeStruct;
        let mut len = 0;
        if self.x != 0. {
            len += 1;
        }
        if self.y != 0. {
            len += 1;
        }
        let mut struct_ser = serializer.serialize_struct("oncraft.render.v2.RenderPoint", len)?;
        if self.x != 0. {
            struct_ser.serialize_field("x", &self.x)?;
        }
        if self.y != 0. {
            struct_ser.serialize_field("y", &self.y)?;
        }
        struct_ser.end()
    }
}
impl<'de> serde::Deserialize<'de> for RenderPoint {
    #[allow(deprecated)]
    fn deserialize<D>(deserializer: D) -> std::result::Result<Self, D::Error>
    where
        D: serde::Deserializer<'de>,
    {
        const FIELDS: &[&str] = &[
            "x",
            "y",
        ];

        #[allow(clippy::enum_variant_names)]
        enum GeneratedField {
            X,
            Y,
            __SkipField__,
        }
        impl<'de> serde::Deserialize<'de> for GeneratedField {
            fn deserialize<D>(deserializer: D) -> std::result::Result<GeneratedField, D::Error>
            where
                D: serde::Deserializer<'de>,
            {
                struct GeneratedVisitor;

                impl serde::de::Visitor<'_> for GeneratedVisitor {
                    type Value = GeneratedField;

                    fn expecting(&self, formatter: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
                        write!(formatter, "expected one of: {:?}", &FIELDS)
                    }

                    #[allow(unused_variables)]
                    fn visit_str<E>(self, value: &str) -> std::result::Result<GeneratedField, E>
                    where
                        E: serde::de::Error,
                    {
                        match value {
                            "x" => Ok(GeneratedField::X),
                            "y" => Ok(GeneratedField::Y),
                            _ => Ok(GeneratedField::__SkipField__),
                        }
                    }
                }
                deserializer.deserialize_identifier(GeneratedVisitor)
            }
        }
        struct GeneratedVisitor;
        impl<'de> serde::de::Visitor<'de> for GeneratedVisitor {
            type Value = RenderPoint;

            fn expecting(&self, formatter: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
                formatter.write_str("struct oncraft.render.v2.RenderPoint")
            }

            fn visit_map<V>(self, mut map_: V) -> std::result::Result<RenderPoint, V::Error>
                where
                    V: serde::de::MapAccess<'de>,
            {
                let mut x__ = None;
                let mut y__ = None;
                while let Some(k) = map_.next_key()? {
                    match k {
                        GeneratedField::X => {
                            if x__.is_some() {
                                return Err(serde::de::Error::duplicate_field("x"));
                            }
                            x__ = 
                                Some(map_.next_value::<::pbjson::private::NumberDeserialize<_>>()?.0)
                            ;
                        }
                        GeneratedField::Y => {
                            if y__.is_some() {
                                return Err(serde::de::Error::duplicate_field("y"));
                            }
                            y__ = 
                                Some(map_.next_value::<::pbjson::private::NumberDeserialize<_>>()?.0)
                            ;
                        }
                        GeneratedField::__SkipField__ => {
                            let _ = map_.next_value::<serde::de::IgnoredAny>()?;
                        }
                    }
                }
                Ok(RenderPoint {
                    x: x__.unwrap_or_default(),
                    y: y__.unwrap_or_default(),
                })
            }
        }
        deserializer.deserialize_struct("oncraft.render.v2.RenderPoint", FIELDS, GeneratedVisitor)
    }
}
impl serde::Serialize for RenderProtocolError {
    #[allow(deprecated)]
    fn serialize<S>(&self, serializer: S) -> std::result::Result<S::Ok, S::Error>
    where
        S: serde::Serializer,
    {
        use serde::ser::SerializeStruct;
        let mut len = 0;
        if self.schema_version != 0 {
            len += 1;
        }
        if !self.code.is_empty() {
            len += 1;
        }
        if !self.message.is_empty() {
            len += 1;
        }
        if self.r#type.is_some() {
            len += 1;
        }
        let mut struct_ser = serializer.serialize_struct("oncraft.render.v2.RenderProtocolError", len)?;
        if self.schema_version != 0 {
            struct_ser.serialize_field("schemaVersion", &self.schema_version)?;
        }
        if !self.code.is_empty() {
            struct_ser.serialize_field("code", &self.code)?;
        }
        if !self.message.is_empty() {
            struct_ser.serialize_field("message", &self.message)?;
        }
        if let Some(v) = self.r#type.as_ref() {
            let v = RenderMessageType::try_from(*v)
                .map_err(|_| serde::ser::Error::custom(format!("Invalid variant {}", *v)))?;
            struct_ser.serialize_field("type", &v)?;
        }
        struct_ser.end()
    }
}
impl<'de> serde::Deserialize<'de> for RenderProtocolError {
    #[allow(deprecated)]
    fn deserialize<D>(deserializer: D) -> std::result::Result<Self, D::Error>
    where
        D: serde::Deserializer<'de>,
    {
        const FIELDS: &[&str] = &[
            "schema_version",
            "schemaVersion",
            "code",
            "message",
            "type",
        ];

        #[allow(clippy::enum_variant_names)]
        enum GeneratedField {
            SchemaVersion,
            Code,
            Message,
            Type,
            __SkipField__,
        }
        impl<'de> serde::Deserialize<'de> for GeneratedField {
            fn deserialize<D>(deserializer: D) -> std::result::Result<GeneratedField, D::Error>
            where
                D: serde::Deserializer<'de>,
            {
                struct GeneratedVisitor;

                impl serde::de::Visitor<'_> for GeneratedVisitor {
                    type Value = GeneratedField;

                    fn expecting(&self, formatter: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
                        write!(formatter, "expected one of: {:?}", &FIELDS)
                    }

                    #[allow(unused_variables)]
                    fn visit_str<E>(self, value: &str) -> std::result::Result<GeneratedField, E>
                    where
                        E: serde::de::Error,
                    {
                        match value {
                            "schemaVersion" | "schema_version" => Ok(GeneratedField::SchemaVersion),
                            "code" => Ok(GeneratedField::Code),
                            "message" => Ok(GeneratedField::Message),
                            "type" => Ok(GeneratedField::Type),
                            _ => Ok(GeneratedField::__SkipField__),
                        }
                    }
                }
                deserializer.deserialize_identifier(GeneratedVisitor)
            }
        }
        struct GeneratedVisitor;
        impl<'de> serde::de::Visitor<'de> for GeneratedVisitor {
            type Value = RenderProtocolError;

            fn expecting(&self, formatter: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
                formatter.write_str("struct oncraft.render.v2.RenderProtocolError")
            }

            fn visit_map<V>(self, mut map_: V) -> std::result::Result<RenderProtocolError, V::Error>
                where
                    V: serde::de::MapAccess<'de>,
            {
                let mut schema_version__ = None;
                let mut code__ = None;
                let mut message__ = None;
                let mut r#type__ = None;
                while let Some(k) = map_.next_key()? {
                    match k {
                        GeneratedField::SchemaVersion => {
                            if schema_version__.is_some() {
                                return Err(serde::de::Error::duplicate_field("schemaVersion"));
                            }
                            schema_version__ = 
                                Some(map_.next_value::<::pbjson::private::NumberDeserialize<_>>()?.0)
                            ;
                        }
                        GeneratedField::Code => {
                            if code__.is_some() {
                                return Err(serde::de::Error::duplicate_field("code"));
                            }
                            code__ = Some(map_.next_value()?);
                        }
                        GeneratedField::Message => {
                            if message__.is_some() {
                                return Err(serde::de::Error::duplicate_field("message"));
                            }
                            message__ = Some(map_.next_value()?);
                        }
                        GeneratedField::Type => {
                            if r#type__.is_some() {
                                return Err(serde::de::Error::duplicate_field("type"));
                            }
                            r#type__ = map_.next_value::<::std::option::Option<RenderMessageType>>()?.map(|x| x as i32);
                        }
                        GeneratedField::__SkipField__ => {
                            let _ = map_.next_value::<serde::de::IgnoredAny>()?;
                        }
                    }
                }
                Ok(RenderProtocolError {
                    schema_version: schema_version__.unwrap_or_default(),
                    code: code__.unwrap_or_default(),
                    message: message__.unwrap_or_default(),
                    r#type: r#type__,
                })
            }
        }
        deserializer.deserialize_struct("oncraft.render.v2.RenderProtocolError", FIELDS, GeneratedVisitor)
    }
}
impl serde::Serialize for RenderReward {
    #[allow(deprecated)]
    fn serialize<S>(&self, serializer: S) -> std::result::Result<S::Ok, S::Error>
    where
        S: serde::Serializer,
    {
        use serde::ser::SerializeStruct;
        let mut len = 0;
        if self.credits != 0 {
            len += 1;
        }
        if !self.items.is_empty() {
            len += 1;
        }
        if !self.reputation.is_empty() {
            len += 1;
        }
        if !self.unlocks.is_empty() {
            len += 1;
        }
        if !self.next_activity_ids.is_empty() {
            len += 1;
        }
        let mut struct_ser = serializer.serialize_struct("oncraft.render.v2.RenderReward", len)?;
        if self.credits != 0 {
            #[allow(clippy::needless_borrow)]
            #[allow(clippy::needless_borrows_for_generic_args)]
            struct_ser.serialize_field("credits", ToString::to_string(&self.credits).as_str())?;
        }
        if !self.items.is_empty() {
            struct_ser.serialize_field("items", &self.items)?;
        }
        if !self.reputation.is_empty() {
            struct_ser.serialize_field("reputation", &self.reputation)?;
        }
        if !self.unlocks.is_empty() {
            struct_ser.serialize_field("unlocks", &self.unlocks)?;
        }
        if !self.next_activity_ids.is_empty() {
            struct_ser.serialize_field("nextActivityIds", &self.next_activity_ids)?;
        }
        struct_ser.end()
    }
}
impl<'de> serde::Deserialize<'de> for RenderReward {
    #[allow(deprecated)]
    fn deserialize<D>(deserializer: D) -> std::result::Result<Self, D::Error>
    where
        D: serde::Deserializer<'de>,
    {
        const FIELDS: &[&str] = &[
            "credits",
            "items",
            "reputation",
            "unlocks",
            "next_activity_ids",
            "nextActivityIds",
        ];

        #[allow(clippy::enum_variant_names)]
        enum GeneratedField {
            Credits,
            Items,
            Reputation,
            Unlocks,
            NextActivityIds,
            __SkipField__,
        }
        impl<'de> serde::Deserialize<'de> for GeneratedField {
            fn deserialize<D>(deserializer: D) -> std::result::Result<GeneratedField, D::Error>
            where
                D: serde::Deserializer<'de>,
            {
                struct GeneratedVisitor;

                impl serde::de::Visitor<'_> for GeneratedVisitor {
                    type Value = GeneratedField;

                    fn expecting(&self, formatter: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
                        write!(formatter, "expected one of: {:?}", &FIELDS)
                    }

                    #[allow(unused_variables)]
                    fn visit_str<E>(self, value: &str) -> std::result::Result<GeneratedField, E>
                    where
                        E: serde::de::Error,
                    {
                        match value {
                            "credits" => Ok(GeneratedField::Credits),
                            "items" => Ok(GeneratedField::Items),
                            "reputation" => Ok(GeneratedField::Reputation),
                            "unlocks" => Ok(GeneratedField::Unlocks),
                            "nextActivityIds" | "next_activity_ids" => Ok(GeneratedField::NextActivityIds),
                            _ => Ok(GeneratedField::__SkipField__),
                        }
                    }
                }
                deserializer.deserialize_identifier(GeneratedVisitor)
            }
        }
        struct GeneratedVisitor;
        impl<'de> serde::de::Visitor<'de> for GeneratedVisitor {
            type Value = RenderReward;

            fn expecting(&self, formatter: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
                formatter.write_str("struct oncraft.render.v2.RenderReward")
            }

            fn visit_map<V>(self, mut map_: V) -> std::result::Result<RenderReward, V::Error>
                where
                    V: serde::de::MapAccess<'de>,
            {
                let mut credits__ = None;
                let mut items__ = None;
                let mut reputation__ = None;
                let mut unlocks__ = None;
                let mut next_activity_ids__ = None;
                while let Some(k) = map_.next_key()? {
                    match k {
                        GeneratedField::Credits => {
                            if credits__.is_some() {
                                return Err(serde::de::Error::duplicate_field("credits"));
                            }
                            credits__ = 
                                Some(map_.next_value::<::pbjson::private::NumberDeserialize<_>>()?.0)
                            ;
                        }
                        GeneratedField::Items => {
                            if items__.is_some() {
                                return Err(serde::de::Error::duplicate_field("items"));
                            }
                            items__ = Some(map_.next_value()?);
                        }
                        GeneratedField::Reputation => {
                            if reputation__.is_some() {
                                return Err(serde::de::Error::duplicate_field("reputation"));
                            }
                            reputation__ = Some(
                                map_.next_value::<std::collections::HashMap<_, ::pbjson::private::NumberDeserialize<i32>>>()?
                                    .into_iter().map(|(k,v)| (k, v.0)).collect()
                            );
                        }
                        GeneratedField::Unlocks => {
                            if unlocks__.is_some() {
                                return Err(serde::de::Error::duplicate_field("unlocks"));
                            }
                            unlocks__ = Some(map_.next_value()?);
                        }
                        GeneratedField::NextActivityIds => {
                            if next_activity_ids__.is_some() {
                                return Err(serde::de::Error::duplicate_field("nextActivityIds"));
                            }
                            next_activity_ids__ = Some(map_.next_value()?);
                        }
                        GeneratedField::__SkipField__ => {
                            let _ = map_.next_value::<serde::de::IgnoredAny>()?;
                        }
                    }
                }
                Ok(RenderReward {
                    credits: credits__.unwrap_or_default(),
                    items: items__.unwrap_or_default(),
                    reputation: reputation__.unwrap_or_default(),
                    unlocks: unlocks__.unwrap_or_default(),
                    next_activity_ids: next_activity_ids__.unwrap_or_default(),
                })
            }
        }
        deserializer.deserialize_struct("oncraft.render.v2.RenderReward", FIELDS, GeneratedVisitor)
    }
}
impl serde::Serialize for RenderRichText {
    #[allow(deprecated)]
    fn serialize<S>(&self, serializer: S) -> std::result::Result<S::Ok, S::Error>
    where
        S: serde::Serializer,
    {
        use serde::ser::SerializeStruct;
        let mut len = 0;
        if !self.segments.is_empty() {
            len += 1;
        }
        let mut struct_ser = serializer.serialize_struct("oncraft.render.v2.RenderRichText", len)?;
        if !self.segments.is_empty() {
            struct_ser.serialize_field("segments", &self.segments)?;
        }
        struct_ser.end()
    }
}
impl<'de> serde::Deserialize<'de> for RenderRichText {
    #[allow(deprecated)]
    fn deserialize<D>(deserializer: D) -> std::result::Result<Self, D::Error>
    where
        D: serde::Deserializer<'de>,
    {
        const FIELDS: &[&str] = &[
            "segments",
        ];

        #[allow(clippy::enum_variant_names)]
        enum GeneratedField {
            Segments,
            __SkipField__,
        }
        impl<'de> serde::Deserialize<'de> for GeneratedField {
            fn deserialize<D>(deserializer: D) -> std::result::Result<GeneratedField, D::Error>
            where
                D: serde::Deserializer<'de>,
            {
                struct GeneratedVisitor;

                impl serde::de::Visitor<'_> for GeneratedVisitor {
                    type Value = GeneratedField;

                    fn expecting(&self, formatter: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
                        write!(formatter, "expected one of: {:?}", &FIELDS)
                    }

                    #[allow(unused_variables)]
                    fn visit_str<E>(self, value: &str) -> std::result::Result<GeneratedField, E>
                    where
                        E: serde::de::Error,
                    {
                        match value {
                            "segments" => Ok(GeneratedField::Segments),
                            _ => Ok(GeneratedField::__SkipField__),
                        }
                    }
                }
                deserializer.deserialize_identifier(GeneratedVisitor)
            }
        }
        struct GeneratedVisitor;
        impl<'de> serde::de::Visitor<'de> for GeneratedVisitor {
            type Value = RenderRichText;

            fn expecting(&self, formatter: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
                formatter.write_str("struct oncraft.render.v2.RenderRichText")
            }

            fn visit_map<V>(self, mut map_: V) -> std::result::Result<RenderRichText, V::Error>
                where
                    V: serde::de::MapAccess<'de>,
            {
                let mut segments__ = None;
                while let Some(k) = map_.next_key()? {
                    match k {
                        GeneratedField::Segments => {
                            if segments__.is_some() {
                                return Err(serde::de::Error::duplicate_field("segments"));
                            }
                            segments__ = Some(map_.next_value()?);
                        }
                        GeneratedField::__SkipField__ => {
                            let _ = map_.next_value::<serde::de::IgnoredAny>()?;
                        }
                    }
                }
                Ok(RenderRichText {
                    segments: segments__.unwrap_or_default(),
                })
            }
        }
        deserializer.deserialize_struct("oncraft.render.v2.RenderRichText", FIELDS, GeneratedVisitor)
    }
}
impl serde::Serialize for RenderShip {
    #[allow(deprecated)]
    fn serialize<S>(&self, serializer: S) -> std::result::Result<S::Ok, S::Error>
    where
        S: serde::Serializer,
    {
        use serde::ser::SerializeStruct;
        let mut len = 0;
        if !self.id.is_empty() {
            len += 1;
        }
        if self.player {
            len += 1;
        }
        if self.position.is_some() {
            len += 1;
        }
        if self.heading != 0. {
            len += 1;
        }
        if self.speed != 0. {
            len += 1;
        }
        if self.hull_hp != 0 {
            len += 1;
        }
        if self.max_hull_hp != 0 {
            len += 1;
        }
        if self.shield_hp != 0 {
            len += 1;
        }
        if self.max_shield_hp != 0 {
            len += 1;
        }
        if !self.model_id.is_empty() {
            len += 1;
        }
        if !self.modules.is_empty() {
            len += 1;
        }
        if !self.weapons.is_empty() {
            len += 1;
        }
        if self.shield_reduction_percent != 0 {
            len += 1;
        }
        if self.autopilot_target.is_some() {
            len += 1;
        }
        let mut struct_ser = serializer.serialize_struct("oncraft.render.v2.RenderShip", len)?;
        if !self.id.is_empty() {
            struct_ser.serialize_field("id", &self.id)?;
        }
        if self.player {
            struct_ser.serialize_field("player", &self.player)?;
        }
        if let Some(v) = self.position.as_ref() {
            struct_ser.serialize_field("position", v)?;
        }
        if self.heading != 0. {
            struct_ser.serialize_field("heading", &self.heading)?;
        }
        if self.speed != 0. {
            struct_ser.serialize_field("speed", &self.speed)?;
        }
        if self.hull_hp != 0 {
            struct_ser.serialize_field("hullHp", &self.hull_hp)?;
        }
        if self.max_hull_hp != 0 {
            struct_ser.serialize_field("maxHullHp", &self.max_hull_hp)?;
        }
        if self.shield_hp != 0 {
            struct_ser.serialize_field("shieldHp", &self.shield_hp)?;
        }
        if self.max_shield_hp != 0 {
            struct_ser.serialize_field("maxShieldHp", &self.max_shield_hp)?;
        }
        if !self.model_id.is_empty() {
            struct_ser.serialize_field("modelId", &self.model_id)?;
        }
        if !self.modules.is_empty() {
            struct_ser.serialize_field("modules", &self.modules)?;
        }
        if !self.weapons.is_empty() {
            struct_ser.serialize_field("weapons", &self.weapons)?;
        }
        if self.shield_reduction_percent != 0 {
            struct_ser.serialize_field("shieldReductionPercent", &self.shield_reduction_percent)?;
        }
        if let Some(v) = self.autopilot_target.as_ref() {
            struct_ser.serialize_field("autopilotTarget", v)?;
        }
        struct_ser.end()
    }
}
impl<'de> serde::Deserialize<'de> for RenderShip {
    #[allow(deprecated)]
    fn deserialize<D>(deserializer: D) -> std::result::Result<Self, D::Error>
    where
        D: serde::Deserializer<'de>,
    {
        const FIELDS: &[&str] = &[
            "id",
            "player",
            "position",
            "heading",
            "speed",
            "hull_hp",
            "hullHp",
            "max_hull_hp",
            "maxHullHp",
            "shield_hp",
            "shieldHp",
            "max_shield_hp",
            "maxShieldHp",
            "model_id",
            "modelId",
            "modules",
            "weapons",
            "shield_reduction_percent",
            "shieldReductionPercent",
            "autopilot_target",
            "autopilotTarget",
        ];

        #[allow(clippy::enum_variant_names)]
        enum GeneratedField {
            Id,
            Player,
            Position,
            Heading,
            Speed,
            HullHp,
            MaxHullHp,
            ShieldHp,
            MaxShieldHp,
            ModelId,
            Modules,
            Weapons,
            ShieldReductionPercent,
            AutopilotTarget,
            __SkipField__,
        }
        impl<'de> serde::Deserialize<'de> for GeneratedField {
            fn deserialize<D>(deserializer: D) -> std::result::Result<GeneratedField, D::Error>
            where
                D: serde::Deserializer<'de>,
            {
                struct GeneratedVisitor;

                impl serde::de::Visitor<'_> for GeneratedVisitor {
                    type Value = GeneratedField;

                    fn expecting(&self, formatter: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
                        write!(formatter, "expected one of: {:?}", &FIELDS)
                    }

                    #[allow(unused_variables)]
                    fn visit_str<E>(self, value: &str) -> std::result::Result<GeneratedField, E>
                    where
                        E: serde::de::Error,
                    {
                        match value {
                            "id" => Ok(GeneratedField::Id),
                            "player" => Ok(GeneratedField::Player),
                            "position" => Ok(GeneratedField::Position),
                            "heading" => Ok(GeneratedField::Heading),
                            "speed" => Ok(GeneratedField::Speed),
                            "hullHp" | "hull_hp" => Ok(GeneratedField::HullHp),
                            "maxHullHp" | "max_hull_hp" => Ok(GeneratedField::MaxHullHp),
                            "shieldHp" | "shield_hp" => Ok(GeneratedField::ShieldHp),
                            "maxShieldHp" | "max_shield_hp" => Ok(GeneratedField::MaxShieldHp),
                            "modelId" | "model_id" => Ok(GeneratedField::ModelId),
                            "modules" => Ok(GeneratedField::Modules),
                            "weapons" => Ok(GeneratedField::Weapons),
                            "shieldReductionPercent" | "shield_reduction_percent" => Ok(GeneratedField::ShieldReductionPercent),
                            "autopilotTarget" | "autopilot_target" => Ok(GeneratedField::AutopilotTarget),
                            _ => Ok(GeneratedField::__SkipField__),
                        }
                    }
                }
                deserializer.deserialize_identifier(GeneratedVisitor)
            }
        }
        struct GeneratedVisitor;
        impl<'de> serde::de::Visitor<'de> for GeneratedVisitor {
            type Value = RenderShip;

            fn expecting(&self, formatter: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
                formatter.write_str("struct oncraft.render.v2.RenderShip")
            }

            fn visit_map<V>(self, mut map_: V) -> std::result::Result<RenderShip, V::Error>
                where
                    V: serde::de::MapAccess<'de>,
            {
                let mut id__ = None;
                let mut player__ = None;
                let mut position__ = None;
                let mut heading__ = None;
                let mut speed__ = None;
                let mut hull_hp__ = None;
                let mut max_hull_hp__ = None;
                let mut shield_hp__ = None;
                let mut max_shield_hp__ = None;
                let mut model_id__ = None;
                let mut modules__ = None;
                let mut weapons__ = None;
                let mut shield_reduction_percent__ = None;
                let mut autopilot_target__ = None;
                while let Some(k) = map_.next_key()? {
                    match k {
                        GeneratedField::Id => {
                            if id__.is_some() {
                                return Err(serde::de::Error::duplicate_field("id"));
                            }
                            id__ = Some(map_.next_value()?);
                        }
                        GeneratedField::Player => {
                            if player__.is_some() {
                                return Err(serde::de::Error::duplicate_field("player"));
                            }
                            player__ = Some(map_.next_value()?);
                        }
                        GeneratedField::Position => {
                            if position__.is_some() {
                                return Err(serde::de::Error::duplicate_field("position"));
                            }
                            position__ = map_.next_value()?;
                        }
                        GeneratedField::Heading => {
                            if heading__.is_some() {
                                return Err(serde::de::Error::duplicate_field("heading"));
                            }
                            heading__ = 
                                Some(map_.next_value::<::pbjson::private::NumberDeserialize<_>>()?.0)
                            ;
                        }
                        GeneratedField::Speed => {
                            if speed__.is_some() {
                                return Err(serde::de::Error::duplicate_field("speed"));
                            }
                            speed__ = 
                                Some(map_.next_value::<::pbjson::private::NumberDeserialize<_>>()?.0)
                            ;
                        }
                        GeneratedField::HullHp => {
                            if hull_hp__.is_some() {
                                return Err(serde::de::Error::duplicate_field("hullHp"));
                            }
                            hull_hp__ = 
                                Some(map_.next_value::<::pbjson::private::NumberDeserialize<_>>()?.0)
                            ;
                        }
                        GeneratedField::MaxHullHp => {
                            if max_hull_hp__.is_some() {
                                return Err(serde::de::Error::duplicate_field("maxHullHp"));
                            }
                            max_hull_hp__ = 
                                Some(map_.next_value::<::pbjson::private::NumberDeserialize<_>>()?.0)
                            ;
                        }
                        GeneratedField::ShieldHp => {
                            if shield_hp__.is_some() {
                                return Err(serde::de::Error::duplicate_field("shieldHp"));
                            }
                            shield_hp__ = 
                                Some(map_.next_value::<::pbjson::private::NumberDeserialize<_>>()?.0)
                            ;
                        }
                        GeneratedField::MaxShieldHp => {
                            if max_shield_hp__.is_some() {
                                return Err(serde::de::Error::duplicate_field("maxShieldHp"));
                            }
                            max_shield_hp__ = 
                                Some(map_.next_value::<::pbjson::private::NumberDeserialize<_>>()?.0)
                            ;
                        }
                        GeneratedField::ModelId => {
                            if model_id__.is_some() {
                                return Err(serde::de::Error::duplicate_field("modelId"));
                            }
                            model_id__ = Some(map_.next_value()?);
                        }
                        GeneratedField::Modules => {
                            if modules__.is_some() {
                                return Err(serde::de::Error::duplicate_field("modules"));
                            }
                            modules__ = Some(map_.next_value()?);
                        }
                        GeneratedField::Weapons => {
                            if weapons__.is_some() {
                                return Err(serde::de::Error::duplicate_field("weapons"));
                            }
                            weapons__ = Some(map_.next_value()?);
                        }
                        GeneratedField::ShieldReductionPercent => {
                            if shield_reduction_percent__.is_some() {
                                return Err(serde::de::Error::duplicate_field("shieldReductionPercent"));
                            }
                            shield_reduction_percent__ = 
                                Some(map_.next_value::<::pbjson::private::NumberDeserialize<_>>()?.0)
                            ;
                        }
                        GeneratedField::AutopilotTarget => {
                            if autopilot_target__.is_some() {
                                return Err(serde::de::Error::duplicate_field("autopilotTarget"));
                            }
                            autopilot_target__ = map_.next_value()?;
                        }
                        GeneratedField::__SkipField__ => {
                            let _ = map_.next_value::<serde::de::IgnoredAny>()?;
                        }
                    }
                }
                Ok(RenderShip {
                    id: id__.unwrap_or_default(),
                    player: player__.unwrap_or_default(),
                    position: position__,
                    heading: heading__.unwrap_or_default(),
                    speed: speed__.unwrap_or_default(),
                    hull_hp: hull_hp__.unwrap_or_default(),
                    max_hull_hp: max_hull_hp__.unwrap_or_default(),
                    shield_hp: shield_hp__.unwrap_or_default(),
                    max_shield_hp: max_shield_hp__.unwrap_or_default(),
                    model_id: model_id__.unwrap_or_default(),
                    modules: modules__.unwrap_or_default(),
                    weapons: weapons__.unwrap_or_default(),
                    shield_reduction_percent: shield_reduction_percent__.unwrap_or_default(),
                    autopilot_target: autopilot_target__,
                })
            }
        }
        deserializer.deserialize_struct("oncraft.render.v2.RenderShip", FIELDS, GeneratedVisitor)
    }
}
impl serde::Serialize for RenderShipDelta {
    #[allow(deprecated)]
    fn serialize<S>(&self, serializer: S) -> std::result::Result<S::Ok, S::Error>
    where
        S: serde::Serializer,
    {
        use serde::ser::SerializeStruct;
        let mut len = 0;
        if !self.id.is_empty() {
            len += 1;
        }
        if self.position.is_some() {
            len += 1;
        }
        if self.heading.is_some() {
            len += 1;
        }
        if self.speed.is_some() {
            len += 1;
        }
        if self.hull_hp.is_some() {
            len += 1;
        }
        if self.shield_hp.is_some() {
            len += 1;
        }
        if self.autopilot_target.is_some() {
            len += 1;
        }
        if self.clears_autopilot {
            len += 1;
        }
        let mut struct_ser = serializer.serialize_struct("oncraft.render.v2.RenderShipDelta", len)?;
        if !self.id.is_empty() {
            struct_ser.serialize_field("id", &self.id)?;
        }
        if let Some(v) = self.position.as_ref() {
            struct_ser.serialize_field("position", v)?;
        }
        if let Some(v) = self.heading.as_ref() {
            struct_ser.serialize_field("heading", v)?;
        }
        if let Some(v) = self.speed.as_ref() {
            struct_ser.serialize_field("speed", v)?;
        }
        if let Some(v) = self.hull_hp.as_ref() {
            struct_ser.serialize_field("hullHp", v)?;
        }
        if let Some(v) = self.shield_hp.as_ref() {
            struct_ser.serialize_field("shieldHp", v)?;
        }
        if let Some(v) = self.autopilot_target.as_ref() {
            struct_ser.serialize_field("autopilotTarget", v)?;
        }
        if self.clears_autopilot {
            struct_ser.serialize_field("clearsAutopilot", &self.clears_autopilot)?;
        }
        struct_ser.end()
    }
}
impl<'de> serde::Deserialize<'de> for RenderShipDelta {
    #[allow(deprecated)]
    fn deserialize<D>(deserializer: D) -> std::result::Result<Self, D::Error>
    where
        D: serde::Deserializer<'de>,
    {
        const FIELDS: &[&str] = &[
            "id",
            "position",
            "heading",
            "speed",
            "hull_hp",
            "hullHp",
            "shield_hp",
            "shieldHp",
            "autopilot_target",
            "autopilotTarget",
            "clears_autopilot",
            "clearsAutopilot",
        ];

        #[allow(clippy::enum_variant_names)]
        enum GeneratedField {
            Id,
            Position,
            Heading,
            Speed,
            HullHp,
            ShieldHp,
            AutopilotTarget,
            ClearsAutopilot,
            __SkipField__,
        }
        impl<'de> serde::Deserialize<'de> for GeneratedField {
            fn deserialize<D>(deserializer: D) -> std::result::Result<GeneratedField, D::Error>
            where
                D: serde::Deserializer<'de>,
            {
                struct GeneratedVisitor;

                impl serde::de::Visitor<'_> for GeneratedVisitor {
                    type Value = GeneratedField;

                    fn expecting(&self, formatter: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
                        write!(formatter, "expected one of: {:?}", &FIELDS)
                    }

                    #[allow(unused_variables)]
                    fn visit_str<E>(self, value: &str) -> std::result::Result<GeneratedField, E>
                    where
                        E: serde::de::Error,
                    {
                        match value {
                            "id" => Ok(GeneratedField::Id),
                            "position" => Ok(GeneratedField::Position),
                            "heading" => Ok(GeneratedField::Heading),
                            "speed" => Ok(GeneratedField::Speed),
                            "hullHp" | "hull_hp" => Ok(GeneratedField::HullHp),
                            "shieldHp" | "shield_hp" => Ok(GeneratedField::ShieldHp),
                            "autopilotTarget" | "autopilot_target" => Ok(GeneratedField::AutopilotTarget),
                            "clearsAutopilot" | "clears_autopilot" => Ok(GeneratedField::ClearsAutopilot),
                            _ => Ok(GeneratedField::__SkipField__),
                        }
                    }
                }
                deserializer.deserialize_identifier(GeneratedVisitor)
            }
        }
        struct GeneratedVisitor;
        impl<'de> serde::de::Visitor<'de> for GeneratedVisitor {
            type Value = RenderShipDelta;

            fn expecting(&self, formatter: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
                formatter.write_str("struct oncraft.render.v2.RenderShipDelta")
            }

            fn visit_map<V>(self, mut map_: V) -> std::result::Result<RenderShipDelta, V::Error>
                where
                    V: serde::de::MapAccess<'de>,
            {
                let mut id__ = None;
                let mut position__ = None;
                let mut heading__ = None;
                let mut speed__ = None;
                let mut hull_hp__ = None;
                let mut shield_hp__ = None;
                let mut autopilot_target__ = None;
                let mut clears_autopilot__ = None;
                while let Some(k) = map_.next_key()? {
                    match k {
                        GeneratedField::Id => {
                            if id__.is_some() {
                                return Err(serde::de::Error::duplicate_field("id"));
                            }
                            id__ = Some(map_.next_value()?);
                        }
                        GeneratedField::Position => {
                            if position__.is_some() {
                                return Err(serde::de::Error::duplicate_field("position"));
                            }
                            position__ = map_.next_value()?;
                        }
                        GeneratedField::Heading => {
                            if heading__.is_some() {
                                return Err(serde::de::Error::duplicate_field("heading"));
                            }
                            heading__ = 
                                map_.next_value::<::std::option::Option<::pbjson::private::NumberDeserialize<_>>>()?.map(|x| x.0)
                            ;
                        }
                        GeneratedField::Speed => {
                            if speed__.is_some() {
                                return Err(serde::de::Error::duplicate_field("speed"));
                            }
                            speed__ = 
                                map_.next_value::<::std::option::Option<::pbjson::private::NumberDeserialize<_>>>()?.map(|x| x.0)
                            ;
                        }
                        GeneratedField::HullHp => {
                            if hull_hp__.is_some() {
                                return Err(serde::de::Error::duplicate_field("hullHp"));
                            }
                            hull_hp__ = 
                                map_.next_value::<::std::option::Option<::pbjson::private::NumberDeserialize<_>>>()?.map(|x| x.0)
                            ;
                        }
                        GeneratedField::ShieldHp => {
                            if shield_hp__.is_some() {
                                return Err(serde::de::Error::duplicate_field("shieldHp"));
                            }
                            shield_hp__ = 
                                map_.next_value::<::std::option::Option<::pbjson::private::NumberDeserialize<_>>>()?.map(|x| x.0)
                            ;
                        }
                        GeneratedField::AutopilotTarget => {
                            if autopilot_target__.is_some() {
                                return Err(serde::de::Error::duplicate_field("autopilotTarget"));
                            }
                            autopilot_target__ = map_.next_value()?;
                        }
                        GeneratedField::ClearsAutopilot => {
                            if clears_autopilot__.is_some() {
                                return Err(serde::de::Error::duplicate_field("clearsAutopilot"));
                            }
                            clears_autopilot__ = Some(map_.next_value()?);
                        }
                        GeneratedField::__SkipField__ => {
                            let _ = map_.next_value::<serde::de::IgnoredAny>()?;
                        }
                    }
                }
                Ok(RenderShipDelta {
                    id: id__.unwrap_or_default(),
                    position: position__,
                    heading: heading__,
                    speed: speed__,
                    hull_hp: hull_hp__,
                    shield_hp: shield_hp__,
                    autopilot_target: autopilot_target__,
                    clears_autopilot: clears_autopilot__.unwrap_or_default(),
                })
            }
        }
        deserializer.deserialize_struct("oncraft.render.v2.RenderShipDelta", FIELDS, GeneratedVisitor)
    }
}
impl serde::Serialize for RenderShot {
    #[allow(deprecated)]
    fn serialize<S>(&self, serializer: S) -> std::result::Result<S::Ok, S::Error>
    where
        S: serde::Serializer,
    {
        use serde::ser::SerializeStruct;
        let mut len = 0;
        if !self.shooter_id.is_empty() {
            len += 1;
        }
        if !self.target_id.is_empty() {
            len += 1;
        }
        if self.from_point.is_some() {
            len += 1;
        }
        if self.to_point.is_some() {
            len += 1;
        }
        if self.damage != 0 {
            len += 1;
        }
        if !self.module_id.is_empty() {
            len += 1;
        }
        if self.slot_index != 0 {
            len += 1;
        }
        if !self.damage_type.is_empty() {
            len += 1;
        }
        if self.volley_index != 0 {
            len += 1;
        }
        if self.delay_ticks != 0 {
            len += 1;
        }
        let mut struct_ser = serializer.serialize_struct("oncraft.render.v2.RenderShot", len)?;
        if !self.shooter_id.is_empty() {
            struct_ser.serialize_field("shooterId", &self.shooter_id)?;
        }
        if !self.target_id.is_empty() {
            struct_ser.serialize_field("targetId", &self.target_id)?;
        }
        if let Some(v) = self.from_point.as_ref() {
            struct_ser.serialize_field("from", v)?;
        }
        if let Some(v) = self.to_point.as_ref() {
            struct_ser.serialize_field("to", v)?;
        }
        if self.damage != 0 {
            struct_ser.serialize_field("damage", &self.damage)?;
        }
        if !self.module_id.is_empty() {
            struct_ser.serialize_field("moduleId", &self.module_id)?;
        }
        if self.slot_index != 0 {
            struct_ser.serialize_field("slotIndex", &self.slot_index)?;
        }
        if !self.damage_type.is_empty() {
            struct_ser.serialize_field("damageType", &self.damage_type)?;
        }
        if self.volley_index != 0 {
            struct_ser.serialize_field("volleyIndex", &self.volley_index)?;
        }
        if self.delay_ticks != 0 {
            struct_ser.serialize_field("delayTicks", &self.delay_ticks)?;
        }
        struct_ser.end()
    }
}
impl<'de> serde::Deserialize<'de> for RenderShot {
    #[allow(deprecated)]
    fn deserialize<D>(deserializer: D) -> std::result::Result<Self, D::Error>
    where
        D: serde::Deserializer<'de>,
    {
        const FIELDS: &[&str] = &[
            "shooter_id",
            "shooterId",
            "target_id",
            "targetId",
            "from_point",
            "from",
            "to_point",
            "to",
            "damage",
            "module_id",
            "moduleId",
            "slot_index",
            "slotIndex",
            "damage_type",
            "damageType",
            "volley_index",
            "volleyIndex",
            "delay_ticks",
            "delayTicks",
        ];

        #[allow(clippy::enum_variant_names)]
        enum GeneratedField {
            ShooterId,
            TargetId,
            FromPoint,
            ToPoint,
            Damage,
            ModuleId,
            SlotIndex,
            DamageType,
            VolleyIndex,
            DelayTicks,
            __SkipField__,
        }
        impl<'de> serde::Deserialize<'de> for GeneratedField {
            fn deserialize<D>(deserializer: D) -> std::result::Result<GeneratedField, D::Error>
            where
                D: serde::Deserializer<'de>,
            {
                struct GeneratedVisitor;

                impl serde::de::Visitor<'_> for GeneratedVisitor {
                    type Value = GeneratedField;

                    fn expecting(&self, formatter: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
                        write!(formatter, "expected one of: {:?}", &FIELDS)
                    }

                    #[allow(unused_variables)]
                    fn visit_str<E>(self, value: &str) -> std::result::Result<GeneratedField, E>
                    where
                        E: serde::de::Error,
                    {
                        match value {
                            "shooterId" | "shooter_id" => Ok(GeneratedField::ShooterId),
                            "targetId" | "target_id" => Ok(GeneratedField::TargetId),
                            "from" | "from_point" => Ok(GeneratedField::FromPoint),
                            "to" | "to_point" => Ok(GeneratedField::ToPoint),
                            "damage" => Ok(GeneratedField::Damage),
                            "moduleId" | "module_id" => Ok(GeneratedField::ModuleId),
                            "slotIndex" | "slot_index" => Ok(GeneratedField::SlotIndex),
                            "damageType" | "damage_type" => Ok(GeneratedField::DamageType),
                            "volleyIndex" | "volley_index" => Ok(GeneratedField::VolleyIndex),
                            "delayTicks" | "delay_ticks" => Ok(GeneratedField::DelayTicks),
                            _ => Ok(GeneratedField::__SkipField__),
                        }
                    }
                }
                deserializer.deserialize_identifier(GeneratedVisitor)
            }
        }
        struct GeneratedVisitor;
        impl<'de> serde::de::Visitor<'de> for GeneratedVisitor {
            type Value = RenderShot;

            fn expecting(&self, formatter: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
                formatter.write_str("struct oncraft.render.v2.RenderShot")
            }

            fn visit_map<V>(self, mut map_: V) -> std::result::Result<RenderShot, V::Error>
                where
                    V: serde::de::MapAccess<'de>,
            {
                let mut shooter_id__ = None;
                let mut target_id__ = None;
                let mut from_point__ = None;
                let mut to_point__ = None;
                let mut damage__ = None;
                let mut module_id__ = None;
                let mut slot_index__ = None;
                let mut damage_type__ = None;
                let mut volley_index__ = None;
                let mut delay_ticks__ = None;
                while let Some(k) = map_.next_key()? {
                    match k {
                        GeneratedField::ShooterId => {
                            if shooter_id__.is_some() {
                                return Err(serde::de::Error::duplicate_field("shooterId"));
                            }
                            shooter_id__ = Some(map_.next_value()?);
                        }
                        GeneratedField::TargetId => {
                            if target_id__.is_some() {
                                return Err(serde::de::Error::duplicate_field("targetId"));
                            }
                            target_id__ = Some(map_.next_value()?);
                        }
                        GeneratedField::FromPoint => {
                            if from_point__.is_some() {
                                return Err(serde::de::Error::duplicate_field("from"));
                            }
                            from_point__ = map_.next_value()?;
                        }
                        GeneratedField::ToPoint => {
                            if to_point__.is_some() {
                                return Err(serde::de::Error::duplicate_field("to"));
                            }
                            to_point__ = map_.next_value()?;
                        }
                        GeneratedField::Damage => {
                            if damage__.is_some() {
                                return Err(serde::de::Error::duplicate_field("damage"));
                            }
                            damage__ = 
                                Some(map_.next_value::<::pbjson::private::NumberDeserialize<_>>()?.0)
                            ;
                        }
                        GeneratedField::ModuleId => {
                            if module_id__.is_some() {
                                return Err(serde::de::Error::duplicate_field("moduleId"));
                            }
                            module_id__ = Some(map_.next_value()?);
                        }
                        GeneratedField::SlotIndex => {
                            if slot_index__.is_some() {
                                return Err(serde::de::Error::duplicate_field("slotIndex"));
                            }
                            slot_index__ = 
                                Some(map_.next_value::<::pbjson::private::NumberDeserialize<_>>()?.0)
                            ;
                        }
                        GeneratedField::DamageType => {
                            if damage_type__.is_some() {
                                return Err(serde::de::Error::duplicate_field("damageType"));
                            }
                            damage_type__ = Some(map_.next_value()?);
                        }
                        GeneratedField::VolleyIndex => {
                            if volley_index__.is_some() {
                                return Err(serde::de::Error::duplicate_field("volleyIndex"));
                            }
                            volley_index__ = 
                                Some(map_.next_value::<::pbjson::private::NumberDeserialize<_>>()?.0)
                            ;
                        }
                        GeneratedField::DelayTicks => {
                            if delay_ticks__.is_some() {
                                return Err(serde::de::Error::duplicate_field("delayTicks"));
                            }
                            delay_ticks__ = 
                                Some(map_.next_value::<::pbjson::private::NumberDeserialize<_>>()?.0)
                            ;
                        }
                        GeneratedField::__SkipField__ => {
                            let _ = map_.next_value::<serde::de::IgnoredAny>()?;
                        }
                    }
                }
                Ok(RenderShot {
                    shooter_id: shooter_id__.unwrap_or_default(),
                    target_id: target_id__.unwrap_or_default(),
                    from_point: from_point__,
                    to_point: to_point__,
                    damage: damage__.unwrap_or_default(),
                    module_id: module_id__.unwrap_or_default(),
                    slot_index: slot_index__.unwrap_or_default(),
                    damage_type: damage_type__.unwrap_or_default(),
                    volley_index: volley_index__.unwrap_or_default(),
                    delay_ticks: delay_ticks__.unwrap_or_default(),
                })
            }
        }
        deserializer.deserialize_struct("oncraft.render.v2.RenderShot", FIELDS, GeneratedVisitor)
    }
}
impl serde::Serialize for RenderSkinnedEntity {
    #[allow(deprecated)]
    fn serialize<S>(&self, serializer: S) -> std::result::Result<S::Ok, S::Error>
    where
        S: serde::Serializer,
    {
        use serde::ser::SerializeStruct;
        let mut len = 0;
        if !self.id.is_empty() {
            len += 1;
        }
        if self.mesh != 0 {
            len += 1;
        }
        if self.position.is_some() {
            len += 1;
        }
        if self.rotation.is_some() {
            len += 1;
        }
        if self.scale.is_some() {
            len += 1;
        }
        if self.base_color.is_some() {
            len += 1;
        }
        if self.metallic != 0. {
            len += 1;
        }
        if self.roughness != 0. {
            len += 1;
        }
        if !self.palette.is_empty() {
            len += 1;
        }
        let mut struct_ser = serializer.serialize_struct("oncraft.render.v2.RenderSkinnedEntity", len)?;
        if !self.id.is_empty() {
            struct_ser.serialize_field("id", &self.id)?;
        }
        if self.mesh != 0 {
            let v = RenderSkinnedMeshKind::try_from(self.mesh)
                .map_err(|_| serde::ser::Error::custom(format!("Invalid variant {}", self.mesh)))?;
            struct_ser.serialize_field("mesh", &v)?;
        }
        if let Some(v) = self.position.as_ref() {
            struct_ser.serialize_field("position", v)?;
        }
        if let Some(v) = self.rotation.as_ref() {
            struct_ser.serialize_field("rotation", v)?;
        }
        if let Some(v) = self.scale.as_ref() {
            struct_ser.serialize_field("scale", v)?;
        }
        if let Some(v) = self.base_color.as_ref() {
            struct_ser.serialize_field("baseColor", v)?;
        }
        if self.metallic != 0. {
            struct_ser.serialize_field("metallic", &self.metallic)?;
        }
        if self.roughness != 0. {
            struct_ser.serialize_field("roughness", &self.roughness)?;
        }
        if !self.palette.is_empty() {
            struct_ser.serialize_field("palette", &self.palette)?;
        }
        struct_ser.end()
    }
}
impl<'de> serde::Deserialize<'de> for RenderSkinnedEntity {
    #[allow(deprecated)]
    fn deserialize<D>(deserializer: D) -> std::result::Result<Self, D::Error>
    where
        D: serde::Deserializer<'de>,
    {
        const FIELDS: &[&str] = &[
            "id",
            "mesh",
            "position",
            "rotation",
            "scale",
            "base_color",
            "baseColor",
            "metallic",
            "roughness",
            "palette",
        ];

        #[allow(clippy::enum_variant_names)]
        enum GeneratedField {
            Id,
            Mesh,
            Position,
            Rotation,
            Scale,
            BaseColor,
            Metallic,
            Roughness,
            Palette,
            __SkipField__,
        }
        impl<'de> serde::Deserialize<'de> for GeneratedField {
            fn deserialize<D>(deserializer: D) -> std::result::Result<GeneratedField, D::Error>
            where
                D: serde::Deserializer<'de>,
            {
                struct GeneratedVisitor;

                impl serde::de::Visitor<'_> for GeneratedVisitor {
                    type Value = GeneratedField;

                    fn expecting(&self, formatter: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
                        write!(formatter, "expected one of: {:?}", &FIELDS)
                    }

                    #[allow(unused_variables)]
                    fn visit_str<E>(self, value: &str) -> std::result::Result<GeneratedField, E>
                    where
                        E: serde::de::Error,
                    {
                        match value {
                            "id" => Ok(GeneratedField::Id),
                            "mesh" => Ok(GeneratedField::Mesh),
                            "position" => Ok(GeneratedField::Position),
                            "rotation" => Ok(GeneratedField::Rotation),
                            "scale" => Ok(GeneratedField::Scale),
                            "baseColor" | "base_color" => Ok(GeneratedField::BaseColor),
                            "metallic" => Ok(GeneratedField::Metallic),
                            "roughness" => Ok(GeneratedField::Roughness),
                            "palette" => Ok(GeneratedField::Palette),
                            _ => Ok(GeneratedField::__SkipField__),
                        }
                    }
                }
                deserializer.deserialize_identifier(GeneratedVisitor)
            }
        }
        struct GeneratedVisitor;
        impl<'de> serde::de::Visitor<'de> for GeneratedVisitor {
            type Value = RenderSkinnedEntity;

            fn expecting(&self, formatter: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
                formatter.write_str("struct oncraft.render.v2.RenderSkinnedEntity")
            }

            fn visit_map<V>(self, mut map_: V) -> std::result::Result<RenderSkinnedEntity, V::Error>
                where
                    V: serde::de::MapAccess<'de>,
            {
                let mut id__ = None;
                let mut mesh__ = None;
                let mut position__ = None;
                let mut rotation__ = None;
                let mut scale__ = None;
                let mut base_color__ = None;
                let mut metallic__ = None;
                let mut roughness__ = None;
                let mut palette__ = None;
                while let Some(k) = map_.next_key()? {
                    match k {
                        GeneratedField::Id => {
                            if id__.is_some() {
                                return Err(serde::de::Error::duplicate_field("id"));
                            }
                            id__ = Some(map_.next_value()?);
                        }
                        GeneratedField::Mesh => {
                            if mesh__.is_some() {
                                return Err(serde::de::Error::duplicate_field("mesh"));
                            }
                            mesh__ = Some(map_.next_value::<RenderSkinnedMeshKind>()? as i32);
                        }
                        GeneratedField::Position => {
                            if position__.is_some() {
                                return Err(serde::de::Error::duplicate_field("position"));
                            }
                            position__ = map_.next_value()?;
                        }
                        GeneratedField::Rotation => {
                            if rotation__.is_some() {
                                return Err(serde::de::Error::duplicate_field("rotation"));
                            }
                            rotation__ = map_.next_value()?;
                        }
                        GeneratedField::Scale => {
                            if scale__.is_some() {
                                return Err(serde::de::Error::duplicate_field("scale"));
                            }
                            scale__ = map_.next_value()?;
                        }
                        GeneratedField::BaseColor => {
                            if base_color__.is_some() {
                                return Err(serde::de::Error::duplicate_field("baseColor"));
                            }
                            base_color__ = map_.next_value()?;
                        }
                        GeneratedField::Metallic => {
                            if metallic__.is_some() {
                                return Err(serde::de::Error::duplicate_field("metallic"));
                            }
                            metallic__ = 
                                Some(map_.next_value::<::pbjson::private::NumberDeserialize<_>>()?.0)
                            ;
                        }
                        GeneratedField::Roughness => {
                            if roughness__.is_some() {
                                return Err(serde::de::Error::duplicate_field("roughness"));
                            }
                            roughness__ = 
                                Some(map_.next_value::<::pbjson::private::NumberDeserialize<_>>()?.0)
                            ;
                        }
                        GeneratedField::Palette => {
                            if palette__.is_some() {
                                return Err(serde::de::Error::duplicate_field("palette"));
                            }
                            palette__ = 
                                Some(map_.next_value::<Vec<::pbjson::private::NumberDeserialize<_>>>()?
                                    .into_iter().map(|x| x.0).collect())
                            ;
                        }
                        GeneratedField::__SkipField__ => {
                            let _ = map_.next_value::<serde::de::IgnoredAny>()?;
                        }
                    }
                }
                Ok(RenderSkinnedEntity {
                    id: id__.unwrap_or_default(),
                    mesh: mesh__.unwrap_or_default(),
                    position: position__,
                    rotation: rotation__,
                    scale: scale__,
                    base_color: base_color__,
                    metallic: metallic__.unwrap_or_default(),
                    roughness: roughness__.unwrap_or_default(),
                    palette: palette__.unwrap_or_default(),
                })
            }
        }
        deserializer.deserialize_struct("oncraft.render.v2.RenderSkinnedEntity", FIELDS, GeneratedVisitor)
    }
}
impl serde::Serialize for RenderSkinnedMeshKind {
    #[allow(deprecated)]
    fn serialize<S>(&self, serializer: S) -> std::result::Result<S::Ok, S::Error>
    where
        S: serde::Serializer,
    {
        let variant = match self {
            Self::Bar => "BAR",
            Self::Capsule => "CAPSULE",
        };
        serializer.serialize_str(variant)
    }
}
impl<'de> serde::Deserialize<'de> for RenderSkinnedMeshKind {
    #[allow(deprecated)]
    fn deserialize<D>(deserializer: D) -> std::result::Result<Self, D::Error>
    where
        D: serde::Deserializer<'de>,
    {
        const FIELDS: &[&str] = &[
            "BAR",
            "CAPSULE",
        ];

        struct GeneratedVisitor;

        impl serde::de::Visitor<'_> for GeneratedVisitor {
            type Value = RenderSkinnedMeshKind;

            fn expecting(&self, formatter: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
                write!(formatter, "expected one of: {:?}", &FIELDS)
            }

            fn visit_i64<E>(self, v: i64) -> std::result::Result<Self::Value, E>
            where
                E: serde::de::Error,
            {
                i32::try_from(v)
                    .ok()
                    .and_then(|x| x.try_into().ok())
                    .ok_or_else(|| {
                        serde::de::Error::invalid_value(serde::de::Unexpected::Signed(v), &self)
                    })
            }

            fn visit_u64<E>(self, v: u64) -> std::result::Result<Self::Value, E>
            where
                E: serde::de::Error,
            {
                i32::try_from(v)
                    .ok()
                    .and_then(|x| x.try_into().ok())
                    .ok_or_else(|| {
                        serde::de::Error::invalid_value(serde::de::Unexpected::Unsigned(v), &self)
                    })
            }

            fn visit_str<E>(self, value: &str) -> std::result::Result<Self::Value, E>
            where
                E: serde::de::Error,
            {
                match value {
                    "BAR" => Ok(RenderSkinnedMeshKind::Bar),
                    "CAPSULE" => Ok(RenderSkinnedMeshKind::Capsule),
                    _ => Err(serde::de::Error::unknown_variant(value, FIELDS)),
                }
            }
        }
        deserializer.deserialize_any(GeneratedVisitor)
    }
}
impl serde::Serialize for RenderSnapshot {
    #[allow(deprecated)]
    fn serialize<S>(&self, serializer: S) -> std::result::Result<S::Ok, S::Error>
    where
        S: serde::Serializer,
    {
        use serde::ser::SerializeStruct;
        let mut len = 0;
        if self.schema_version != 0 {
            len += 1;
        }
        if self.sequence != 0 {
            len += 1;
        }
        if self.tick != 0 {
            len += 1;
        }
        if !self.system_id.is_empty() {
            len += 1;
        }
        if self.world_phase != 0 {
            len += 1;
        }
        if !self.ships.is_empty() {
            len += 1;
        }
        if !self.bodies.is_empty() {
            len += 1;
        }
        if self.combat.is_some() {
            len += 1;
        }
        if self.location.is_some() {
            len += 1;
        }
        if self.interaction.is_some() {
            len += 1;
        }
        if !self.jump_points.is_empty() {
            len += 1;
        }
        if self.star.is_some() {
            len += 1;
        }
        if self.r#type.is_some() {
            len += 1;
        }
        if self.render_origin.is_some() {
            len += 1;
        }
        if self.space_unit.is_some() {
            len += 1;
        }
        if !self.skinned_entities.is_empty() {
            len += 1;
        }
        if !self.model_instances.is_empty() {
            len += 1;
        }
        if !self.particle_emitters.is_empty() {
            len += 1;
        }
        let mut struct_ser = serializer.serialize_struct("oncraft.render.v2.RenderSnapshot", len)?;
        if self.schema_version != 0 {
            struct_ser.serialize_field("schemaVersion", &self.schema_version)?;
        }
        if self.sequence != 0 {
            #[allow(clippy::needless_borrow)]
            #[allow(clippy::needless_borrows_for_generic_args)]
            struct_ser.serialize_field("sequence", ToString::to_string(&self.sequence).as_str())?;
        }
        if self.tick != 0 {
            #[allow(clippy::needless_borrow)]
            #[allow(clippy::needless_borrows_for_generic_args)]
            struct_ser.serialize_field("tick", ToString::to_string(&self.tick).as_str())?;
        }
        if !self.system_id.is_empty() {
            struct_ser.serialize_field("systemId", &self.system_id)?;
        }
        if self.world_phase != 0 {
            let v = RenderWorldPhase::try_from(self.world_phase)
                .map_err(|_| serde::ser::Error::custom(format!("Invalid variant {}", self.world_phase)))?;
            struct_ser.serialize_field("worldPhase", &v)?;
        }
        if !self.ships.is_empty() {
            struct_ser.serialize_field("ships", &self.ships)?;
        }
        if !self.bodies.is_empty() {
            struct_ser.serialize_field("bodies", &self.bodies)?;
        }
        if let Some(v) = self.combat.as_ref() {
            struct_ser.serialize_field("combat", v)?;
        }
        if let Some(v) = self.location.as_ref() {
            struct_ser.serialize_field("location", v)?;
        }
        if let Some(v) = self.interaction.as_ref() {
            struct_ser.serialize_field("interaction", v)?;
        }
        if !self.jump_points.is_empty() {
            struct_ser.serialize_field("jumpPoints", &self.jump_points)?;
        }
        if let Some(v) = self.star.as_ref() {
            struct_ser.serialize_field("star", v)?;
        }
        if let Some(v) = self.r#type.as_ref() {
            let v = RenderMessageType::try_from(*v)
                .map_err(|_| serde::ser::Error::custom(format!("Invalid variant {}", *v)))?;
            struct_ser.serialize_field("type", &v)?;
        }
        if let Some(v) = self.render_origin.as_ref() {
            struct_ser.serialize_field("renderOrigin", v)?;
        }
        if let Some(v) = self.space_unit.as_ref() {
            struct_ser.serialize_field("spaceUnit", v)?;
        }
        if !self.skinned_entities.is_empty() {
            struct_ser.serialize_field("skinnedEntities", &self.skinned_entities)?;
        }
        if !self.model_instances.is_empty() {
            struct_ser.serialize_field("modelInstances", &self.model_instances)?;
        }
        if !self.particle_emitters.is_empty() {
            struct_ser.serialize_field("particleEmitters", &self.particle_emitters)?;
        }
        struct_ser.end()
    }
}
impl<'de> serde::Deserialize<'de> for RenderSnapshot {
    #[allow(deprecated)]
    fn deserialize<D>(deserializer: D) -> std::result::Result<Self, D::Error>
    where
        D: serde::Deserializer<'de>,
    {
        const FIELDS: &[&str] = &[
            "schema_version",
            "schemaVersion",
            "sequence",
            "tick",
            "system_id",
            "systemId",
            "world_phase",
            "worldPhase",
            "ships",
            "bodies",
            "combat",
            "location",
            "interaction",
            "jump_points",
            "jumpPoints",
            "star",
            "type",
            "render_origin",
            "renderOrigin",
            "space_unit",
            "spaceUnit",
            "skinned_entities",
            "skinnedEntities",
            "model_instances",
            "modelInstances",
            "particle_emitters",
            "particleEmitters",
        ];

        #[allow(clippy::enum_variant_names)]
        enum GeneratedField {
            SchemaVersion,
            Sequence,
            Tick,
            SystemId,
            WorldPhase,
            Ships,
            Bodies,
            Combat,
            Location,
            Interaction,
            JumpPoints,
            Star,
            Type,
            RenderOrigin,
            SpaceUnit,
            SkinnedEntities,
            ModelInstances,
            ParticleEmitters,
            __SkipField__,
        }
        impl<'de> serde::Deserialize<'de> for GeneratedField {
            fn deserialize<D>(deserializer: D) -> std::result::Result<GeneratedField, D::Error>
            where
                D: serde::Deserializer<'de>,
            {
                struct GeneratedVisitor;

                impl serde::de::Visitor<'_> for GeneratedVisitor {
                    type Value = GeneratedField;

                    fn expecting(&self, formatter: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
                        write!(formatter, "expected one of: {:?}", &FIELDS)
                    }

                    #[allow(unused_variables)]
                    fn visit_str<E>(self, value: &str) -> std::result::Result<GeneratedField, E>
                    where
                        E: serde::de::Error,
                    {
                        match value {
                            "schemaVersion" | "schema_version" => Ok(GeneratedField::SchemaVersion),
                            "sequence" => Ok(GeneratedField::Sequence),
                            "tick" => Ok(GeneratedField::Tick),
                            "systemId" | "system_id" => Ok(GeneratedField::SystemId),
                            "worldPhase" | "world_phase" => Ok(GeneratedField::WorldPhase),
                            "ships" => Ok(GeneratedField::Ships),
                            "bodies" => Ok(GeneratedField::Bodies),
                            "combat" => Ok(GeneratedField::Combat),
                            "location" => Ok(GeneratedField::Location),
                            "interaction" => Ok(GeneratedField::Interaction),
                            "jumpPoints" | "jump_points" => Ok(GeneratedField::JumpPoints),
                            "star" => Ok(GeneratedField::Star),
                            "type" => Ok(GeneratedField::Type),
                            "renderOrigin" | "render_origin" => Ok(GeneratedField::RenderOrigin),
                            "spaceUnit" | "space_unit" => Ok(GeneratedField::SpaceUnit),
                            "skinnedEntities" | "skinned_entities" => Ok(GeneratedField::SkinnedEntities),
                            "modelInstances" | "model_instances" => Ok(GeneratedField::ModelInstances),
                            "particleEmitters" | "particle_emitters" => Ok(GeneratedField::ParticleEmitters),
                            _ => Ok(GeneratedField::__SkipField__),
                        }
                    }
                }
                deserializer.deserialize_identifier(GeneratedVisitor)
            }
        }
        struct GeneratedVisitor;
        impl<'de> serde::de::Visitor<'de> for GeneratedVisitor {
            type Value = RenderSnapshot;

            fn expecting(&self, formatter: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
                formatter.write_str("struct oncraft.render.v2.RenderSnapshot")
            }

            fn visit_map<V>(self, mut map_: V) -> std::result::Result<RenderSnapshot, V::Error>
                where
                    V: serde::de::MapAccess<'de>,
            {
                let mut schema_version__ = None;
                let mut sequence__ = None;
                let mut tick__ = None;
                let mut system_id__ = None;
                let mut world_phase__ = None;
                let mut ships__ = None;
                let mut bodies__ = None;
                let mut combat__ = None;
                let mut location__ = None;
                let mut interaction__ = None;
                let mut jump_points__ = None;
                let mut star__ = None;
                let mut r#type__ = None;
                let mut render_origin__ = None;
                let mut space_unit__ = None;
                let mut skinned_entities__ = None;
                let mut model_instances__ = None;
                let mut particle_emitters__ = None;
                while let Some(k) = map_.next_key()? {
                    match k {
                        GeneratedField::SchemaVersion => {
                            if schema_version__.is_some() {
                                return Err(serde::de::Error::duplicate_field("schemaVersion"));
                            }
                            schema_version__ = 
                                Some(map_.next_value::<::pbjson::private::NumberDeserialize<_>>()?.0)
                            ;
                        }
                        GeneratedField::Sequence => {
                            if sequence__.is_some() {
                                return Err(serde::de::Error::duplicate_field("sequence"));
                            }
                            sequence__ = 
                                Some(map_.next_value::<::pbjson::private::NumberDeserialize<_>>()?.0)
                            ;
                        }
                        GeneratedField::Tick => {
                            if tick__.is_some() {
                                return Err(serde::de::Error::duplicate_field("tick"));
                            }
                            tick__ = 
                                Some(map_.next_value::<::pbjson::private::NumberDeserialize<_>>()?.0)
                            ;
                        }
                        GeneratedField::SystemId => {
                            if system_id__.is_some() {
                                return Err(serde::de::Error::duplicate_field("systemId"));
                            }
                            system_id__ = Some(map_.next_value()?);
                        }
                        GeneratedField::WorldPhase => {
                            if world_phase__.is_some() {
                                return Err(serde::de::Error::duplicate_field("worldPhase"));
                            }
                            world_phase__ = Some(map_.next_value::<RenderWorldPhase>()? as i32);
                        }
                        GeneratedField::Ships => {
                            if ships__.is_some() {
                                return Err(serde::de::Error::duplicate_field("ships"));
                            }
                            ships__ = Some(map_.next_value()?);
                        }
                        GeneratedField::Bodies => {
                            if bodies__.is_some() {
                                return Err(serde::de::Error::duplicate_field("bodies"));
                            }
                            bodies__ = Some(map_.next_value()?);
                        }
                        GeneratedField::Combat => {
                            if combat__.is_some() {
                                return Err(serde::de::Error::duplicate_field("combat"));
                            }
                            combat__ = map_.next_value()?;
                        }
                        GeneratedField::Location => {
                            if location__.is_some() {
                                return Err(serde::de::Error::duplicate_field("location"));
                            }
                            location__ = map_.next_value()?;
                        }
                        GeneratedField::Interaction => {
                            if interaction__.is_some() {
                                return Err(serde::de::Error::duplicate_field("interaction"));
                            }
                            interaction__ = map_.next_value()?;
                        }
                        GeneratedField::JumpPoints => {
                            if jump_points__.is_some() {
                                return Err(serde::de::Error::duplicate_field("jumpPoints"));
                            }
                            jump_points__ = Some(map_.next_value()?);
                        }
                        GeneratedField::Star => {
                            if star__.is_some() {
                                return Err(serde::de::Error::duplicate_field("star"));
                            }
                            star__ = map_.next_value()?;
                        }
                        GeneratedField::Type => {
                            if r#type__.is_some() {
                                return Err(serde::de::Error::duplicate_field("type"));
                            }
                            r#type__ = map_.next_value::<::std::option::Option<RenderMessageType>>()?.map(|x| x as i32);
                        }
                        GeneratedField::RenderOrigin => {
                            if render_origin__.is_some() {
                                return Err(serde::de::Error::duplicate_field("renderOrigin"));
                            }
                            render_origin__ = map_.next_value()?;
                        }
                        GeneratedField::SpaceUnit => {
                            if space_unit__.is_some() {
                                return Err(serde::de::Error::duplicate_field("spaceUnit"));
                            }
                            space_unit__ = 
                                map_.next_value::<::std::option::Option<::pbjson::private::NumberDeserialize<_>>>()?.map(|x| x.0)
                            ;
                        }
                        GeneratedField::SkinnedEntities => {
                            if skinned_entities__.is_some() {
                                return Err(serde::de::Error::duplicate_field("skinnedEntities"));
                            }
                            skinned_entities__ = Some(map_.next_value()?);
                        }
                        GeneratedField::ModelInstances => {
                            if model_instances__.is_some() {
                                return Err(serde::de::Error::duplicate_field("modelInstances"));
                            }
                            model_instances__ = Some(map_.next_value()?);
                        }
                        GeneratedField::ParticleEmitters => {
                            if particle_emitters__.is_some() {
                                return Err(serde::de::Error::duplicate_field("particleEmitters"));
                            }
                            particle_emitters__ = Some(map_.next_value()?);
                        }
                        GeneratedField::__SkipField__ => {
                            let _ = map_.next_value::<serde::de::IgnoredAny>()?;
                        }
                    }
                }
                Ok(RenderSnapshot {
                    schema_version: schema_version__.unwrap_or_default(),
                    sequence: sequence__.unwrap_or_default(),
                    tick: tick__.unwrap_or_default(),
                    system_id: system_id__.unwrap_or_default(),
                    world_phase: world_phase__.unwrap_or_default(),
                    ships: ships__.unwrap_or_default(),
                    bodies: bodies__.unwrap_or_default(),
                    combat: combat__,
                    location: location__,
                    interaction: interaction__,
                    jump_points: jump_points__.unwrap_or_default(),
                    star: star__,
                    r#type: r#type__,
                    render_origin: render_origin__,
                    space_unit: space_unit__,
                    skinned_entities: skinned_entities__.unwrap_or_default(),
                    model_instances: model_instances__.unwrap_or_default(),
                    particle_emitters: particle_emitters__.unwrap_or_default(),
                })
            }
        }
        deserializer.deserialize_struct("oncraft.render.v2.RenderSnapshot", FIELDS, GeneratedVisitor)
    }
}
impl serde::Serialize for RenderSnapshotDelta {
    #[allow(deprecated)]
    fn serialize<S>(&self, serializer: S) -> std::result::Result<S::Ok, S::Error>
    where
        S: serde::Serializer,
    {
        use serde::ser::SerializeStruct;
        let mut len = 0;
        if self.schema_version != 0 {
            len += 1;
        }
        if self.sequence != 0 {
            len += 1;
        }
        if self.base_sequence != 0 {
            len += 1;
        }
        if self.tick != 0 {
            len += 1;
        }
        if !self.ships.is_empty() {
            len += 1;
        }
        if !self.added_ships.is_empty() {
            len += 1;
        }
        if !self.removed_ship_ids.is_empty() {
            len += 1;
        }
        if self.combat.is_some() {
            len += 1;
        }
        if self.clears_combat {
            len += 1;
        }
        if self.location.is_some() {
            len += 1;
        }
        if self.interaction.is_some() {
            len += 1;
        }
        if self.clears_interaction {
            len += 1;
        }
        if self.r#type.is_some() {
            len += 1;
        }
        let mut struct_ser = serializer.serialize_struct("oncraft.render.v2.RenderSnapshotDelta", len)?;
        if self.schema_version != 0 {
            struct_ser.serialize_field("schemaVersion", &self.schema_version)?;
        }
        if self.sequence != 0 {
            #[allow(clippy::needless_borrow)]
            #[allow(clippy::needless_borrows_for_generic_args)]
            struct_ser.serialize_field("sequence", ToString::to_string(&self.sequence).as_str())?;
        }
        if self.base_sequence != 0 {
            #[allow(clippy::needless_borrow)]
            #[allow(clippy::needless_borrows_for_generic_args)]
            struct_ser.serialize_field("baseSequence", ToString::to_string(&self.base_sequence).as_str())?;
        }
        if self.tick != 0 {
            #[allow(clippy::needless_borrow)]
            #[allow(clippy::needless_borrows_for_generic_args)]
            struct_ser.serialize_field("tick", ToString::to_string(&self.tick).as_str())?;
        }
        if !self.ships.is_empty() {
            struct_ser.serialize_field("ships", &self.ships)?;
        }
        if !self.added_ships.is_empty() {
            struct_ser.serialize_field("addedShips", &self.added_ships)?;
        }
        if !self.removed_ship_ids.is_empty() {
            struct_ser.serialize_field("removedShipIds", &self.removed_ship_ids)?;
        }
        if let Some(v) = self.combat.as_ref() {
            struct_ser.serialize_field("combat", v)?;
        }
        if self.clears_combat {
            struct_ser.serialize_field("clearsCombat", &self.clears_combat)?;
        }
        if let Some(v) = self.location.as_ref() {
            struct_ser.serialize_field("location", v)?;
        }
        if let Some(v) = self.interaction.as_ref() {
            struct_ser.serialize_field("interaction", v)?;
        }
        if self.clears_interaction {
            struct_ser.serialize_field("clearsInteraction", &self.clears_interaction)?;
        }
        if let Some(v) = self.r#type.as_ref() {
            let v = RenderMessageType::try_from(*v)
                .map_err(|_| serde::ser::Error::custom(format!("Invalid variant {}", *v)))?;
            struct_ser.serialize_field("type", &v)?;
        }
        struct_ser.end()
    }
}
impl<'de> serde::Deserialize<'de> for RenderSnapshotDelta {
    #[allow(deprecated)]
    fn deserialize<D>(deserializer: D) -> std::result::Result<Self, D::Error>
    where
        D: serde::Deserializer<'de>,
    {
        const FIELDS: &[&str] = &[
            "schema_version",
            "schemaVersion",
            "sequence",
            "base_sequence",
            "baseSequence",
            "tick",
            "ships",
            "added_ships",
            "addedShips",
            "removed_ship_ids",
            "removedShipIds",
            "combat",
            "clears_combat",
            "clearsCombat",
            "location",
            "interaction",
            "clears_interaction",
            "clearsInteraction",
            "type",
        ];

        #[allow(clippy::enum_variant_names)]
        enum GeneratedField {
            SchemaVersion,
            Sequence,
            BaseSequence,
            Tick,
            Ships,
            AddedShips,
            RemovedShipIds,
            Combat,
            ClearsCombat,
            Location,
            Interaction,
            ClearsInteraction,
            Type,
            __SkipField__,
        }
        impl<'de> serde::Deserialize<'de> for GeneratedField {
            fn deserialize<D>(deserializer: D) -> std::result::Result<GeneratedField, D::Error>
            where
                D: serde::Deserializer<'de>,
            {
                struct GeneratedVisitor;

                impl serde::de::Visitor<'_> for GeneratedVisitor {
                    type Value = GeneratedField;

                    fn expecting(&self, formatter: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
                        write!(formatter, "expected one of: {:?}", &FIELDS)
                    }

                    #[allow(unused_variables)]
                    fn visit_str<E>(self, value: &str) -> std::result::Result<GeneratedField, E>
                    where
                        E: serde::de::Error,
                    {
                        match value {
                            "schemaVersion" | "schema_version" => Ok(GeneratedField::SchemaVersion),
                            "sequence" => Ok(GeneratedField::Sequence),
                            "baseSequence" | "base_sequence" => Ok(GeneratedField::BaseSequence),
                            "tick" => Ok(GeneratedField::Tick),
                            "ships" => Ok(GeneratedField::Ships),
                            "addedShips" | "added_ships" => Ok(GeneratedField::AddedShips),
                            "removedShipIds" | "removed_ship_ids" => Ok(GeneratedField::RemovedShipIds),
                            "combat" => Ok(GeneratedField::Combat),
                            "clearsCombat" | "clears_combat" => Ok(GeneratedField::ClearsCombat),
                            "location" => Ok(GeneratedField::Location),
                            "interaction" => Ok(GeneratedField::Interaction),
                            "clearsInteraction" | "clears_interaction" => Ok(GeneratedField::ClearsInteraction),
                            "type" => Ok(GeneratedField::Type),
                            _ => Ok(GeneratedField::__SkipField__),
                        }
                    }
                }
                deserializer.deserialize_identifier(GeneratedVisitor)
            }
        }
        struct GeneratedVisitor;
        impl<'de> serde::de::Visitor<'de> for GeneratedVisitor {
            type Value = RenderSnapshotDelta;

            fn expecting(&self, formatter: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
                formatter.write_str("struct oncraft.render.v2.RenderSnapshotDelta")
            }

            fn visit_map<V>(self, mut map_: V) -> std::result::Result<RenderSnapshotDelta, V::Error>
                where
                    V: serde::de::MapAccess<'de>,
            {
                let mut schema_version__ = None;
                let mut sequence__ = None;
                let mut base_sequence__ = None;
                let mut tick__ = None;
                let mut ships__ = None;
                let mut added_ships__ = None;
                let mut removed_ship_ids__ = None;
                let mut combat__ = None;
                let mut clears_combat__ = None;
                let mut location__ = None;
                let mut interaction__ = None;
                let mut clears_interaction__ = None;
                let mut r#type__ = None;
                while let Some(k) = map_.next_key()? {
                    match k {
                        GeneratedField::SchemaVersion => {
                            if schema_version__.is_some() {
                                return Err(serde::de::Error::duplicate_field("schemaVersion"));
                            }
                            schema_version__ = 
                                Some(map_.next_value::<::pbjson::private::NumberDeserialize<_>>()?.0)
                            ;
                        }
                        GeneratedField::Sequence => {
                            if sequence__.is_some() {
                                return Err(serde::de::Error::duplicate_field("sequence"));
                            }
                            sequence__ = 
                                Some(map_.next_value::<::pbjson::private::NumberDeserialize<_>>()?.0)
                            ;
                        }
                        GeneratedField::BaseSequence => {
                            if base_sequence__.is_some() {
                                return Err(serde::de::Error::duplicate_field("baseSequence"));
                            }
                            base_sequence__ = 
                                Some(map_.next_value::<::pbjson::private::NumberDeserialize<_>>()?.0)
                            ;
                        }
                        GeneratedField::Tick => {
                            if tick__.is_some() {
                                return Err(serde::de::Error::duplicate_field("tick"));
                            }
                            tick__ = 
                                Some(map_.next_value::<::pbjson::private::NumberDeserialize<_>>()?.0)
                            ;
                        }
                        GeneratedField::Ships => {
                            if ships__.is_some() {
                                return Err(serde::de::Error::duplicate_field("ships"));
                            }
                            ships__ = Some(map_.next_value()?);
                        }
                        GeneratedField::AddedShips => {
                            if added_ships__.is_some() {
                                return Err(serde::de::Error::duplicate_field("addedShips"));
                            }
                            added_ships__ = Some(map_.next_value()?);
                        }
                        GeneratedField::RemovedShipIds => {
                            if removed_ship_ids__.is_some() {
                                return Err(serde::de::Error::duplicate_field("removedShipIds"));
                            }
                            removed_ship_ids__ = Some(map_.next_value()?);
                        }
                        GeneratedField::Combat => {
                            if combat__.is_some() {
                                return Err(serde::de::Error::duplicate_field("combat"));
                            }
                            combat__ = map_.next_value()?;
                        }
                        GeneratedField::ClearsCombat => {
                            if clears_combat__.is_some() {
                                return Err(serde::de::Error::duplicate_field("clearsCombat"));
                            }
                            clears_combat__ = Some(map_.next_value()?);
                        }
                        GeneratedField::Location => {
                            if location__.is_some() {
                                return Err(serde::de::Error::duplicate_field("location"));
                            }
                            location__ = map_.next_value()?;
                        }
                        GeneratedField::Interaction => {
                            if interaction__.is_some() {
                                return Err(serde::de::Error::duplicate_field("interaction"));
                            }
                            interaction__ = map_.next_value()?;
                        }
                        GeneratedField::ClearsInteraction => {
                            if clears_interaction__.is_some() {
                                return Err(serde::de::Error::duplicate_field("clearsInteraction"));
                            }
                            clears_interaction__ = Some(map_.next_value()?);
                        }
                        GeneratedField::Type => {
                            if r#type__.is_some() {
                                return Err(serde::de::Error::duplicate_field("type"));
                            }
                            r#type__ = map_.next_value::<::std::option::Option<RenderMessageType>>()?.map(|x| x as i32);
                        }
                        GeneratedField::__SkipField__ => {
                            let _ = map_.next_value::<serde::de::IgnoredAny>()?;
                        }
                    }
                }
                Ok(RenderSnapshotDelta {
                    schema_version: schema_version__.unwrap_or_default(),
                    sequence: sequence__.unwrap_or_default(),
                    base_sequence: base_sequence__.unwrap_or_default(),
                    tick: tick__.unwrap_or_default(),
                    ships: ships__.unwrap_or_default(),
                    added_ships: added_ships__.unwrap_or_default(),
                    removed_ship_ids: removed_ship_ids__.unwrap_or_default(),
                    combat: combat__,
                    clears_combat: clears_combat__.unwrap_or_default(),
                    location: location__,
                    interaction: interaction__,
                    clears_interaction: clears_interaction__.unwrap_or_default(),
                    r#type: r#type__,
                })
            }
        }
        deserializer.deserialize_struct("oncraft.render.v2.RenderSnapshotDelta", FIELDS, GeneratedVisitor)
    }
}
impl serde::Serialize for RenderStar {
    #[allow(deprecated)]
    fn serialize<S>(&self, serializer: S) -> std::result::Result<S::Ok, S::Error>
    where
        S: serde::Serializer,
    {
        use serde::ser::SerializeStruct;
        let mut len = 0;
        if !self.star_class.is_empty() {
            len += 1;
        }
        if self.position.is_some() {
            len += 1;
        }
        if self.radius != 0. {
            len += 1;
        }
        let mut struct_ser = serializer.serialize_struct("oncraft.render.v2.RenderStar", len)?;
        if !self.star_class.is_empty() {
            struct_ser.serialize_field("starClass", &self.star_class)?;
        }
        if let Some(v) = self.position.as_ref() {
            struct_ser.serialize_field("position", v)?;
        }
        if self.radius != 0. {
            struct_ser.serialize_field("radius", &self.radius)?;
        }
        struct_ser.end()
    }
}
impl<'de> serde::Deserialize<'de> for RenderStar {
    #[allow(deprecated)]
    fn deserialize<D>(deserializer: D) -> std::result::Result<Self, D::Error>
    where
        D: serde::Deserializer<'de>,
    {
        const FIELDS: &[&str] = &[
            "star_class",
            "starClass",
            "position",
            "radius",
        ];

        #[allow(clippy::enum_variant_names)]
        enum GeneratedField {
            StarClass,
            Position,
            Radius,
            __SkipField__,
        }
        impl<'de> serde::Deserialize<'de> for GeneratedField {
            fn deserialize<D>(deserializer: D) -> std::result::Result<GeneratedField, D::Error>
            where
                D: serde::Deserializer<'de>,
            {
                struct GeneratedVisitor;

                impl serde::de::Visitor<'_> for GeneratedVisitor {
                    type Value = GeneratedField;

                    fn expecting(&self, formatter: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
                        write!(formatter, "expected one of: {:?}", &FIELDS)
                    }

                    #[allow(unused_variables)]
                    fn visit_str<E>(self, value: &str) -> std::result::Result<GeneratedField, E>
                    where
                        E: serde::de::Error,
                    {
                        match value {
                            "starClass" | "star_class" => Ok(GeneratedField::StarClass),
                            "position" => Ok(GeneratedField::Position),
                            "radius" => Ok(GeneratedField::Radius),
                            _ => Ok(GeneratedField::__SkipField__),
                        }
                    }
                }
                deserializer.deserialize_identifier(GeneratedVisitor)
            }
        }
        struct GeneratedVisitor;
        impl<'de> serde::de::Visitor<'de> for GeneratedVisitor {
            type Value = RenderStar;

            fn expecting(&self, formatter: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
                formatter.write_str("struct oncraft.render.v2.RenderStar")
            }

            fn visit_map<V>(self, mut map_: V) -> std::result::Result<RenderStar, V::Error>
                where
                    V: serde::de::MapAccess<'de>,
            {
                let mut star_class__ = None;
                let mut position__ = None;
                let mut radius__ = None;
                while let Some(k) = map_.next_key()? {
                    match k {
                        GeneratedField::StarClass => {
                            if star_class__.is_some() {
                                return Err(serde::de::Error::duplicate_field("starClass"));
                            }
                            star_class__ = Some(map_.next_value()?);
                        }
                        GeneratedField::Position => {
                            if position__.is_some() {
                                return Err(serde::de::Error::duplicate_field("position"));
                            }
                            position__ = map_.next_value()?;
                        }
                        GeneratedField::Radius => {
                            if radius__.is_some() {
                                return Err(serde::de::Error::duplicate_field("radius"));
                            }
                            radius__ = 
                                Some(map_.next_value::<::pbjson::private::NumberDeserialize<_>>()?.0)
                            ;
                        }
                        GeneratedField::__SkipField__ => {
                            let _ = map_.next_value::<serde::de::IgnoredAny>()?;
                        }
                    }
                }
                Ok(RenderStar {
                    star_class: star_class__.unwrap_or_default(),
                    position: position__,
                    radius: radius__.unwrap_or_default(),
                })
            }
        }
        deserializer.deserialize_struct("oncraft.render.v2.RenderStar", FIELDS, GeneratedVisitor)
    }
}
impl serde::Serialize for RenderTextSegment {
    #[allow(deprecated)]
    fn serialize<S>(&self, serializer: S) -> std::result::Result<S::Ok, S::Error>
    where
        S: serde::Serializer,
    {
        use serde::ser::SerializeStruct;
        let mut len = 0;
        if !self.text.is_empty() {
            len += 1;
        }
        if self.token.is_some() {
            len += 1;
        }
        if self.bold {
            len += 1;
        }
        let mut struct_ser = serializer.serialize_struct("oncraft.render.v2.RenderTextSegment", len)?;
        if !self.text.is_empty() {
            struct_ser.serialize_field("text", &self.text)?;
        }
        if let Some(v) = self.token.as_ref() {
            struct_ser.serialize_field("token", v)?;
        }
        if self.bold {
            struct_ser.serialize_field("bold", &self.bold)?;
        }
        struct_ser.end()
    }
}
impl<'de> serde::Deserialize<'de> for RenderTextSegment {
    #[allow(deprecated)]
    fn deserialize<D>(deserializer: D) -> std::result::Result<Self, D::Error>
    where
        D: serde::Deserializer<'de>,
    {
        const FIELDS: &[&str] = &[
            "text",
            "token",
            "bold",
        ];

        #[allow(clippy::enum_variant_names)]
        enum GeneratedField {
            Text,
            Token,
            Bold,
            __SkipField__,
        }
        impl<'de> serde::Deserialize<'de> for GeneratedField {
            fn deserialize<D>(deserializer: D) -> std::result::Result<GeneratedField, D::Error>
            where
                D: serde::Deserializer<'de>,
            {
                struct GeneratedVisitor;

                impl serde::de::Visitor<'_> for GeneratedVisitor {
                    type Value = GeneratedField;

                    fn expecting(&self, formatter: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
                        write!(formatter, "expected one of: {:?}", &FIELDS)
                    }

                    #[allow(unused_variables)]
                    fn visit_str<E>(self, value: &str) -> std::result::Result<GeneratedField, E>
                    where
                        E: serde::de::Error,
                    {
                        match value {
                            "text" => Ok(GeneratedField::Text),
                            "token" => Ok(GeneratedField::Token),
                            "bold" => Ok(GeneratedField::Bold),
                            _ => Ok(GeneratedField::__SkipField__),
                        }
                    }
                }
                deserializer.deserialize_identifier(GeneratedVisitor)
            }
        }
        struct GeneratedVisitor;
        impl<'de> serde::de::Visitor<'de> for GeneratedVisitor {
            type Value = RenderTextSegment;

            fn expecting(&self, formatter: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
                formatter.write_str("struct oncraft.render.v2.RenderTextSegment")
            }

            fn visit_map<V>(self, mut map_: V) -> std::result::Result<RenderTextSegment, V::Error>
                where
                    V: serde::de::MapAccess<'de>,
            {
                let mut text__ = None;
                let mut token__ = None;
                let mut bold__ = None;
                while let Some(k) = map_.next_key()? {
                    match k {
                        GeneratedField::Text => {
                            if text__.is_some() {
                                return Err(serde::de::Error::duplicate_field("text"));
                            }
                            text__ = Some(map_.next_value()?);
                        }
                        GeneratedField::Token => {
                            if token__.is_some() {
                                return Err(serde::de::Error::duplicate_field("token"));
                            }
                            token__ = map_.next_value()?;
                        }
                        GeneratedField::Bold => {
                            if bold__.is_some() {
                                return Err(serde::de::Error::duplicate_field("bold"));
                            }
                            bold__ = Some(map_.next_value()?);
                        }
                        GeneratedField::__SkipField__ => {
                            let _ = map_.next_value::<serde::de::IgnoredAny>()?;
                        }
                    }
                }
                Ok(RenderTextSegment {
                    text: text__.unwrap_or_default(),
                    token: token__,
                    bold: bold__.unwrap_or_default(),
                })
            }
        }
        deserializer.deserialize_struct("oncraft.render.v2.RenderTextSegment", FIELDS, GeneratedVisitor)
    }
}
impl serde::Serialize for RenderVector3 {
    #[allow(deprecated)]
    fn serialize<S>(&self, serializer: S) -> std::result::Result<S::Ok, S::Error>
    where
        S: serde::Serializer,
    {
        use serde::ser::SerializeStruct;
        let mut len = 0;
        if self.x != 0. {
            len += 1;
        }
        if self.y != 0. {
            len += 1;
        }
        if self.z != 0. {
            len += 1;
        }
        let mut struct_ser = serializer.serialize_struct("oncraft.render.v2.RenderVector3", len)?;
        if self.x != 0. {
            struct_ser.serialize_field("x", &self.x)?;
        }
        if self.y != 0. {
            struct_ser.serialize_field("y", &self.y)?;
        }
        if self.z != 0. {
            struct_ser.serialize_field("z", &self.z)?;
        }
        struct_ser.end()
    }
}
impl<'de> serde::Deserialize<'de> for RenderVector3 {
    #[allow(deprecated)]
    fn deserialize<D>(deserializer: D) -> std::result::Result<Self, D::Error>
    where
        D: serde::Deserializer<'de>,
    {
        const FIELDS: &[&str] = &[
            "x",
            "y",
            "z",
        ];

        #[allow(clippy::enum_variant_names)]
        enum GeneratedField {
            X,
            Y,
            Z,
            __SkipField__,
        }
        impl<'de> serde::Deserialize<'de> for GeneratedField {
            fn deserialize<D>(deserializer: D) -> std::result::Result<GeneratedField, D::Error>
            where
                D: serde::Deserializer<'de>,
            {
                struct GeneratedVisitor;

                impl serde::de::Visitor<'_> for GeneratedVisitor {
                    type Value = GeneratedField;

                    fn expecting(&self, formatter: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
                        write!(formatter, "expected one of: {:?}", &FIELDS)
                    }

                    #[allow(unused_variables)]
                    fn visit_str<E>(self, value: &str) -> std::result::Result<GeneratedField, E>
                    where
                        E: serde::de::Error,
                    {
                        match value {
                            "x" => Ok(GeneratedField::X),
                            "y" => Ok(GeneratedField::Y),
                            "z" => Ok(GeneratedField::Z),
                            _ => Ok(GeneratedField::__SkipField__),
                        }
                    }
                }
                deserializer.deserialize_identifier(GeneratedVisitor)
            }
        }
        struct GeneratedVisitor;
        impl<'de> serde::de::Visitor<'de> for GeneratedVisitor {
            type Value = RenderVector3;

            fn expecting(&self, formatter: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
                formatter.write_str("struct oncraft.render.v2.RenderVector3")
            }

            fn visit_map<V>(self, mut map_: V) -> std::result::Result<RenderVector3, V::Error>
                where
                    V: serde::de::MapAccess<'de>,
            {
                let mut x__ = None;
                let mut y__ = None;
                let mut z__ = None;
                while let Some(k) = map_.next_key()? {
                    match k {
                        GeneratedField::X => {
                            if x__.is_some() {
                                return Err(serde::de::Error::duplicate_field("x"));
                            }
                            x__ = 
                                Some(map_.next_value::<::pbjson::private::NumberDeserialize<_>>()?.0)
                            ;
                        }
                        GeneratedField::Y => {
                            if y__.is_some() {
                                return Err(serde::de::Error::duplicate_field("y"));
                            }
                            y__ = 
                                Some(map_.next_value::<::pbjson::private::NumberDeserialize<_>>()?.0)
                            ;
                        }
                        GeneratedField::Z => {
                            if z__.is_some() {
                                return Err(serde::de::Error::duplicate_field("z"));
                            }
                            z__ = 
                                Some(map_.next_value::<::pbjson::private::NumberDeserialize<_>>()?.0)
                            ;
                        }
                        GeneratedField::__SkipField__ => {
                            let _ = map_.next_value::<serde::de::IgnoredAny>()?;
                        }
                    }
                }
                Ok(RenderVector3 {
                    x: x__.unwrap_or_default(),
                    y: y__.unwrap_or_default(),
                    z: z__.unwrap_or_default(),
                })
            }
        }
        deserializer.deserialize_struct("oncraft.render.v2.RenderVector3", FIELDS, GeneratedVisitor)
    }
}
impl serde::Serialize for RenderWeapon {
    #[allow(deprecated)]
    fn serialize<S>(&self, serializer: S) -> std::result::Result<S::Ok, S::Error>
    where
        S: serde::Serializer,
    {
        use serde::ser::SerializeStruct;
        let mut len = 0;
        if self.slot_index != 0 {
            len += 1;
        }
        if !self.module_id.is_empty() {
            len += 1;
        }
        if self.damage != 0 {
            len += 1;
        }
        if self.range != 0 {
            len += 1;
        }
        if self.initiative != 0 {
            len += 1;
        }
        if !self.damage_type.is_empty() {
            len += 1;
        }
        let mut struct_ser = serializer.serialize_struct("oncraft.render.v2.RenderWeapon", len)?;
        if self.slot_index != 0 {
            struct_ser.serialize_field("slotIndex", &self.slot_index)?;
        }
        if !self.module_id.is_empty() {
            struct_ser.serialize_field("moduleId", &self.module_id)?;
        }
        if self.damage != 0 {
            struct_ser.serialize_field("damage", &self.damage)?;
        }
        if self.range != 0 {
            struct_ser.serialize_field("range", &self.range)?;
        }
        if self.initiative != 0 {
            struct_ser.serialize_field("initiative", &self.initiative)?;
        }
        if !self.damage_type.is_empty() {
            struct_ser.serialize_field("damageType", &self.damage_type)?;
        }
        struct_ser.end()
    }
}
impl<'de> serde::Deserialize<'de> for RenderWeapon {
    #[allow(deprecated)]
    fn deserialize<D>(deserializer: D) -> std::result::Result<Self, D::Error>
    where
        D: serde::Deserializer<'de>,
    {
        const FIELDS: &[&str] = &[
            "slot_index",
            "slotIndex",
            "module_id",
            "moduleId",
            "damage",
            "range",
            "initiative",
            "damage_type",
            "damageType",
        ];

        #[allow(clippy::enum_variant_names)]
        enum GeneratedField {
            SlotIndex,
            ModuleId,
            Damage,
            Range,
            Initiative,
            DamageType,
            __SkipField__,
        }
        impl<'de> serde::Deserialize<'de> for GeneratedField {
            fn deserialize<D>(deserializer: D) -> std::result::Result<GeneratedField, D::Error>
            where
                D: serde::Deserializer<'de>,
            {
                struct GeneratedVisitor;

                impl serde::de::Visitor<'_> for GeneratedVisitor {
                    type Value = GeneratedField;

                    fn expecting(&self, formatter: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
                        write!(formatter, "expected one of: {:?}", &FIELDS)
                    }

                    #[allow(unused_variables)]
                    fn visit_str<E>(self, value: &str) -> std::result::Result<GeneratedField, E>
                    where
                        E: serde::de::Error,
                    {
                        match value {
                            "slotIndex" | "slot_index" => Ok(GeneratedField::SlotIndex),
                            "moduleId" | "module_id" => Ok(GeneratedField::ModuleId),
                            "damage" => Ok(GeneratedField::Damage),
                            "range" => Ok(GeneratedField::Range),
                            "initiative" => Ok(GeneratedField::Initiative),
                            "damageType" | "damage_type" => Ok(GeneratedField::DamageType),
                            _ => Ok(GeneratedField::__SkipField__),
                        }
                    }
                }
                deserializer.deserialize_identifier(GeneratedVisitor)
            }
        }
        struct GeneratedVisitor;
        impl<'de> serde::de::Visitor<'de> for GeneratedVisitor {
            type Value = RenderWeapon;

            fn expecting(&self, formatter: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
                formatter.write_str("struct oncraft.render.v2.RenderWeapon")
            }

            fn visit_map<V>(self, mut map_: V) -> std::result::Result<RenderWeapon, V::Error>
                where
                    V: serde::de::MapAccess<'de>,
            {
                let mut slot_index__ = None;
                let mut module_id__ = None;
                let mut damage__ = None;
                let mut range__ = None;
                let mut initiative__ = None;
                let mut damage_type__ = None;
                while let Some(k) = map_.next_key()? {
                    match k {
                        GeneratedField::SlotIndex => {
                            if slot_index__.is_some() {
                                return Err(serde::de::Error::duplicate_field("slotIndex"));
                            }
                            slot_index__ = 
                                Some(map_.next_value::<::pbjson::private::NumberDeserialize<_>>()?.0)
                            ;
                        }
                        GeneratedField::ModuleId => {
                            if module_id__.is_some() {
                                return Err(serde::de::Error::duplicate_field("moduleId"));
                            }
                            module_id__ = Some(map_.next_value()?);
                        }
                        GeneratedField::Damage => {
                            if damage__.is_some() {
                                return Err(serde::de::Error::duplicate_field("damage"));
                            }
                            damage__ = 
                                Some(map_.next_value::<::pbjson::private::NumberDeserialize<_>>()?.0)
                            ;
                        }
                        GeneratedField::Range => {
                            if range__.is_some() {
                                return Err(serde::de::Error::duplicate_field("range"));
                            }
                            range__ = 
                                Some(map_.next_value::<::pbjson::private::NumberDeserialize<_>>()?.0)
                            ;
                        }
                        GeneratedField::Initiative => {
                            if initiative__.is_some() {
                                return Err(serde::de::Error::duplicate_field("initiative"));
                            }
                            initiative__ = 
                                Some(map_.next_value::<::pbjson::private::NumberDeserialize<_>>()?.0)
                            ;
                        }
                        GeneratedField::DamageType => {
                            if damage_type__.is_some() {
                                return Err(serde::de::Error::duplicate_field("damageType"));
                            }
                            damage_type__ = Some(map_.next_value()?);
                        }
                        GeneratedField::__SkipField__ => {
                            let _ = map_.next_value::<serde::de::IgnoredAny>()?;
                        }
                    }
                }
                Ok(RenderWeapon {
                    slot_index: slot_index__.unwrap_or_default(),
                    module_id: module_id__.unwrap_or_default(),
                    damage: damage__.unwrap_or_default(),
                    range: range__.unwrap_or_default(),
                    initiative: initiative__.unwrap_or_default(),
                    damage_type: damage_type__.unwrap_or_default(),
                })
            }
        }
        deserializer.deserialize_struct("oncraft.render.v2.RenderWeapon", FIELDS, GeneratedVisitor)
    }
}
impl serde::Serialize for RenderWeaponTarget {
    #[allow(deprecated)]
    fn serialize<S>(&self, serializer: S) -> std::result::Result<S::Ok, S::Error>
    where
        S: serde::Serializer,
    {
        use serde::ser::SerializeStruct;
        let mut len = 0;
        if self.slot_index != 0 {
            len += 1;
        }
        if !self.target_id.is_empty() {
            len += 1;
        }
        let mut struct_ser = serializer.serialize_struct("oncraft.render.v2.RenderWeaponTarget", len)?;
        if self.slot_index != 0 {
            struct_ser.serialize_field("slotIndex", &self.slot_index)?;
        }
        if !self.target_id.is_empty() {
            struct_ser.serialize_field("targetId", &self.target_id)?;
        }
        struct_ser.end()
    }
}
impl<'de> serde::Deserialize<'de> for RenderWeaponTarget {
    #[allow(deprecated)]
    fn deserialize<D>(deserializer: D) -> std::result::Result<Self, D::Error>
    where
        D: serde::Deserializer<'de>,
    {
        const FIELDS: &[&str] = &[
            "slot_index",
            "slotIndex",
            "target_id",
            "targetId",
        ];

        #[allow(clippy::enum_variant_names)]
        enum GeneratedField {
            SlotIndex,
            TargetId,
            __SkipField__,
        }
        impl<'de> serde::Deserialize<'de> for GeneratedField {
            fn deserialize<D>(deserializer: D) -> std::result::Result<GeneratedField, D::Error>
            where
                D: serde::Deserializer<'de>,
            {
                struct GeneratedVisitor;

                impl serde::de::Visitor<'_> for GeneratedVisitor {
                    type Value = GeneratedField;

                    fn expecting(&self, formatter: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
                        write!(formatter, "expected one of: {:?}", &FIELDS)
                    }

                    #[allow(unused_variables)]
                    fn visit_str<E>(self, value: &str) -> std::result::Result<GeneratedField, E>
                    where
                        E: serde::de::Error,
                    {
                        match value {
                            "slotIndex" | "slot_index" => Ok(GeneratedField::SlotIndex),
                            "targetId" | "target_id" => Ok(GeneratedField::TargetId),
                            _ => Ok(GeneratedField::__SkipField__),
                        }
                    }
                }
                deserializer.deserialize_identifier(GeneratedVisitor)
            }
        }
        struct GeneratedVisitor;
        impl<'de> serde::de::Visitor<'de> for GeneratedVisitor {
            type Value = RenderWeaponTarget;

            fn expecting(&self, formatter: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
                formatter.write_str("struct oncraft.render.v2.RenderWeaponTarget")
            }

            fn visit_map<V>(self, mut map_: V) -> std::result::Result<RenderWeaponTarget, V::Error>
                where
                    V: serde::de::MapAccess<'de>,
            {
                let mut slot_index__ = None;
                let mut target_id__ = None;
                while let Some(k) = map_.next_key()? {
                    match k {
                        GeneratedField::SlotIndex => {
                            if slot_index__.is_some() {
                                return Err(serde::de::Error::duplicate_field("slotIndex"));
                            }
                            slot_index__ = 
                                Some(map_.next_value::<::pbjson::private::NumberDeserialize<_>>()?.0)
                            ;
                        }
                        GeneratedField::TargetId => {
                            if target_id__.is_some() {
                                return Err(serde::de::Error::duplicate_field("targetId"));
                            }
                            target_id__ = Some(map_.next_value()?);
                        }
                        GeneratedField::__SkipField__ => {
                            let _ = map_.next_value::<serde::de::IgnoredAny>()?;
                        }
                    }
                }
                Ok(RenderWeaponTarget {
                    slot_index: slot_index__.unwrap_or_default(),
                    target_id: target_id__.unwrap_or_default(),
                })
            }
        }
        deserializer.deserialize_struct("oncraft.render.v2.RenderWeaponTarget", FIELDS, GeneratedVisitor)
    }
}
impl serde::Serialize for RenderWorldPhase {
    #[allow(deprecated)]
    fn serialize<S>(&self, serializer: S) -> std::result::Result<S::Ok, S::Error>
    where
        S: serde::Serializer,
    {
        let variant = match self {
            Self::Planning => "PLANNING",
            Self::Resolving => "RESOLVING",
        };
        serializer.serialize_str(variant)
    }
}
impl<'de> serde::Deserialize<'de> for RenderWorldPhase {
    #[allow(deprecated)]
    fn deserialize<D>(deserializer: D) -> std::result::Result<Self, D::Error>
    where
        D: serde::Deserializer<'de>,
    {
        const FIELDS: &[&str] = &[
            "PLANNING",
            "RESOLVING",
        ];

        struct GeneratedVisitor;

        impl serde::de::Visitor<'_> for GeneratedVisitor {
            type Value = RenderWorldPhase;

            fn expecting(&self, formatter: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
                write!(formatter, "expected one of: {:?}", &FIELDS)
            }

            fn visit_i64<E>(self, v: i64) -> std::result::Result<Self::Value, E>
            where
                E: serde::de::Error,
            {
                i32::try_from(v)
                    .ok()
                    .and_then(|x| x.try_into().ok())
                    .ok_or_else(|| {
                        serde::de::Error::invalid_value(serde::de::Unexpected::Signed(v), &self)
                    })
            }

            fn visit_u64<E>(self, v: u64) -> std::result::Result<Self::Value, E>
            where
                E: serde::de::Error,
            {
                i32::try_from(v)
                    .ok()
                    .and_then(|x| x.try_into().ok())
                    .ok_or_else(|| {
                        serde::de::Error::invalid_value(serde::de::Unexpected::Unsigned(v), &self)
                    })
            }

            fn visit_str<E>(self, value: &str) -> std::result::Result<Self::Value, E>
            where
                E: serde::de::Error,
            {
                match value {
                    "PLANNING" => Ok(RenderWorldPhase::Planning),
                    "RESOLVING" => Ok(RenderWorldPhase::Resolving),
                    _ => Err(serde::de::Error::unknown_variant(value, FIELDS)),
                }
            }
        }
        deserializer.deserialize_any(GeneratedVisitor)
    }
}
