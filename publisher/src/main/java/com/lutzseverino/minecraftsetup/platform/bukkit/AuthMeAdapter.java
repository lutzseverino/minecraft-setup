package com.lutzseverino.minecraftsetup.platform.bukkit;

import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.EventPriority;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.PluginManager;

public final class AuthMeAdapter implements AuthMeLoginListener.Confirmation {
  private final Plugin authMe;
  private final Class<? extends Event> login;
  private final Method player;
  private final Method instance;
  private final Method authenticated;

  public AuthMeAdapter(PluginManager manager) {
    authMe = manager.getPlugin("AuthMe");
    if (authMe == null || !authMe.isEnabled()) {
      throw new IllegalArgumentException("gate.authme requires AuthMe 6 installed and enabled");
    }
    try {
      var loader = authMe.getClass().getClassLoader();
      login = loader.loadClass("fr.xephi.authme.events.LoginEvent").asSubclass(Event.class);
      player = login.getMethod("getPlayer");
      var api = loader.loadClass("fr.xephi.authme.api.v3.AuthMeApi");
      instance = api.getMethod("getInstance");
      authenticated = api.getMethod("isAuthenticated", Player.class);
      if (!Player.class.isAssignableFrom(player.getReturnType())
          || Modifier.isStatic(player.getModifiers())
          || !Modifier.isStatic(instance.getModifiers())
          || !api.isInstance(instance.invoke(null))
          || authenticated.getReturnType() != boolean.class
          || Modifier.isStatic(authenticated.getModifiers())) {
        throw new NoSuchMethodException("Unexpected AuthMe signature");
      }
    } catch (ReflectiveOperationException | LinkageError | ClassCastException ex) {
      throw new IllegalArgumentException(
          "gate.authme requires AuthMe 6 LoginEvent and AuthMeApi v3 isAuthenticated(Player)", ex);
    }
  }

  public void register(Plugin owner, AuthMeLoginListener listener) {
    owner
        .getServer()
        .getPluginManager()
        .registerEvent(
            login,
            listener,
            EventPriority.HIGHEST,
            (ignored, event) -> {
              Player connected = null;
              if (login.isInstance(event) && !event.isAsynchronous()) {
                try {
                  connected = (Player) player.invoke(event);
                } catch (ReflectiveOperationException | LinkageError ex) {
                  // A missing connection is handled by the same refusal as a failed API check.
                }
              }
              listener.login(connected);
            },
            owner);
  }

  @Override
  public boolean enabled() {
    return authMe.isEnabled();
  }

  @Override
  public boolean authenticated(Player candidate) {
    try {
      return authMe.isEnabled()
          && authMe.getServer().getPlayer(candidate.getUniqueId()) == candidate
          && Boolean.TRUE.equals(authenticated.invoke(instance.invoke(null), candidate));
    } catch (ReflectiveOperationException | RuntimeException | LinkageError ex) {
      return false;
    }
  }
}
