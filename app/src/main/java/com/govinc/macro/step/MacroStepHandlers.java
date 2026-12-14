package com.govinc.macro.step;

import com.govinc.macro.model.MacroStepType;
import org.springframework.stereotype.Component;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/** Finds the handler of a step type. */
@Component
public class MacroStepHandlers {

    private final Map<MacroStepType, MacroStepHandler> handlers = new EnumMap<>(MacroStepType.class);

    public MacroStepHandlers(List<MacroStepHandler> all) {
        all.forEach(h -> handlers.put(h.type(), h));
    }

    public MacroStepHandler get(MacroStepType type) {
        return handlers.get(type);
    }

    public List<MacroStepType> types() {
        return List.copyOf(handlers.keySet());
    }
}
