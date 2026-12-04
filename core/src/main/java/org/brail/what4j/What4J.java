package org.brail.what4j;

import org.brail.what4j.core.BindingsLoader;
import org.brail.what4j.core.EncodingModule;
import org.brail.what4j.core.FetchModule;
import org.brail.what4j.core.LoadableModule;
import org.brail.what4j.core.PerformanceModule;
import org.brail.what4j.core.StreamsModule;
import org.brail.what4j.core.URLModule;
import org.mozilla.javascript.Context;
import org.mozilla.javascript.VarScope;

import java.io.IOException;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * This is the main loader for the system. It loads the requested modules into the specified scope.
 */
public class What4J {
  private static final Map<String, LoadableModule> MODULES;
  private static final Map<String, List<String>> DEPENDENCIES;
  private static final Object LOADED_KEY = new Object();

  private final LoadContext lc;
  private final EventLoop eventLoop;

  static {
    MODULES = new HashMap<>();
    MODULES.put("Encoding", EncodingModule::load);
    MODULES.put("Fetch", FetchModule::load);
    MODULES.put("Performance", PerformanceModule::load);
    MODULES.put("Streams", StreamsModule::load);
    MODULES.put("URL", URLModule::load);

    DEPENDENCIES = new HashMap<>();
    DEPENDENCIES.put("Fetch", List.of("URL", "Streams", "Encoding"));
  }

  public What4J(Context cx, VarScope scope) {
    var loader = new BindingsLoader();
    var getBindings = loader.makeGetBindings(cx, scope);
    lc = () -> getBindings;
    eventLoop = EventLoop.getOrCreate(scope);
  }

  public EventLoop getEventLoop() {
    return eventLoop;
  }

  @SuppressWarnings("unchecked")
  private static Set<String> getLoadedModules(VarScope scope) {
    var top = org.mozilla.javascript.ScriptableObject.getTopLevelScope(scope);
    Object existing = top.getAssociatedValue(LOADED_KEY);
    if (existing instanceof Set<?> set) {
      return (Set<String>) set;
    }
    return (Set<String>) top.associateValue(LOADED_KEY, new HashSet<String>());
  }

  public void load(Context cx, VarScope scope, String moduleName) {
    var loader = MODULES.get(moduleName);
    if (loader == null) {
      throw new IllegalArgumentException("Unknown module: " + moduleName);
    }
    var loaded = getLoadedModules(scope);
    if (loaded.contains(moduleName)) {
      return;
    }
    for (var dep : DEPENDENCIES.getOrDefault(moduleName, List.of())) {
      load(cx, scope, dep);
    }
    try {
      loader.load(cx, scope, lc);
      loaded.add(moduleName);
    } catch (IOException e) {
      throw new IllegalArgumentException("Failed to load module: " + moduleName, e);
    }
  }
}
