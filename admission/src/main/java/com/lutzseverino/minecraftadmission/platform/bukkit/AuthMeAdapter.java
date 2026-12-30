package com.lutzseverino.minecraftadmission.platform.bukkit;

import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.function.Consumer;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.EventPriority;
import org.bukkit.plugin.Plugin;

public final class AuthMeAdapter implements AdmissionListener.Accounts {
  private final Plugin owner;
  private final Plugin authMe;
  private final PlayerEvent login;
  private final PlayerEvent registration;
  private final Object api;
  private final Method authenticated;
  private final Method unregister;

  public AuthMeAdapter(Plugin owner) {
    this.owner = owner;
    authMe = owner.getServer().getPluginManager().getPlugin("AuthMe");
    if (authMe == null || !authMe.isEnabled()) {
      throw new IllegalArgumentException(
          "MinecraftAdmission requires AuthMe 6 installed and enabled");
    }
    try {
      var loader = authMe.getClass().getClassLoader();
      login = PlayerEvent.load(loader, "LoginEvent");
      registration = PlayerEvent.load(loader, "RegisterEvent");
      var type = loader.loadClass("fr.xephi.authme.api.v3.AuthMeApi");
      var instance = type.getMethod("getInstance");
      authenticated = type.getMethod("isAuthenticated", Player.class);
      unregister = type.getMethod("forceUnregister", Player.class);
      if (!Modifier.isStatic(instance.getModifiers()))
        throw new NoSuchMethodException("AuthMeApi.getInstance");
      api = instance.invoke(null);
      if (!type.isInstance(api)
          || authenticated.getReturnType() != boolean.class
          || Modifier.isStatic(authenticated.getModifiers())
          || unregister.getReturnType() != void.class
          || Modifier.isStatic(unregister.getModifiers())) {
        throw new NoSuchMethodException("Unexpected AuthMe signature");
      }
    } catch (ReflectiveOperationException | LinkageError | ClassCastException ex) {
      throw new IllegalArgumentException(
          "MinecraftAdmission requires AuthMe 6 LoginEvent, RegisterEvent and AuthMeApi v3 isAuthenticated(Player) and forceUnregister(Player)",
          ex);
    }
  }

  private record PlayerEvent(Class<? extends Event> type, Method player) {
    static PlayerEvent load(ClassLoader loader, String name) throws ReflectiveOperationException {
      var type = loader.loadClass("fr.xephi.authme.events." + name).asSubclass(Event.class);
      var player = type.getMethod("getPlayer");
      if (!Player.class.isAssignableFrom(player.getReturnType())
          || Modifier.isStatic(player.getModifiers()))
        throw new NoSuchMethodException(name + ".getPlayer");
      return new PlayerEvent(type, player);
    }

    void register(Plugin owner, AdmissionListener listener, Consumer<Player> handle) {
      owner
          .getServer()
          .getPluginManager()
          .registerEvent(
              type,
              listener,
              EventPriority.LOWEST,
              (ignored, event) -> {
                if (!type.isInstance(event) || event.isAsynchronous()) return;
                Player connected;
                try {
                  connected = (Player) player.invoke(event);
                } catch (ReflectiveOperationException | LinkageError ex) {
                  owner
                      .getLogger()
                      .warning("Could not read the player from AuthMe " + type.getSimpleName());
                  return;
                }
                if (connected != null) handle.accept(connected);
              },
              owner);
    }
  }

  public void register(AdmissionListener listener) {
    login.register(owner, listener, listener::login);
    registration.register(owner, listener, listener::registered);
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
          && Boolean.TRUE.equals(authenticated.invoke(api, candidate));
    } catch (ReflectiveOperationException | RuntimeException | LinkageError ex) {
      return false;
    }
  }

  @Override
  public void unregister(Player player) {
    try {
      unregister.invoke(api, player);
    } catch (ReflectiveOperationException | RuntimeException | LinkageError ex) {
      owner
          .getLogger()
          .warning(
              "Could not remove the new AuthMe account for "
                  + player.getName()
                  + ". Run authme unregister "
                  + player.getName()
                  + " in the console.");
    }
  }
}
