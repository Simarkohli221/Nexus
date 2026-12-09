import { createContext, useContext, useEffect, useState } from "react";
import { authApi, onSessionExpired } from "../services/api.js";

const AuthContext = createContext(null);

export const AuthProvider = ({ children }) => {
  const [user, setUser] = useState(null);
  const [token, setToken] = useState(null);
  const [loading, setLoading] = useState(true);

  useEffect(() => {
    const t = localStorage.getItem("nexus_token");
    const u = localStorage.getItem("nexus_user");
    if (t && u) {
      setToken(t);
      try { setUser(JSON.parse(u)); } catch {}
    }
    setLoading(false);
    // The server rejected the token (expired or invalid): end the session in the UI too.
    return onSessionExpired(() => {
      setToken(null);
      setUser(null);
    });
  }, []);

  const login = (token, user) => {
    localStorage.setItem("nexus_token", token);
    localStorage.setItem("nexus_user", JSON.stringify(user));
    setToken(token);
    setUser(user);
  };

  const logout = () => {
    // Tokens are stateless; the server call is informational and must not block logout.
    authApi.logout().catch(() => {});
    localStorage.removeItem("nexus_token");
    localStorage.removeItem("nexus_user");
    setToken(null);
    setUser(null);
  };

  return (
    <AuthContext.Provider value={{ user, token, loading, login, logout }}>
      {children}
    </AuthContext.Provider>
  );
};

export const useAuth = () => useContext(AuthContext);
