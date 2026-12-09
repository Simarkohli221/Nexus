import { render } from "@testing-library/react";
import { MemoryRouter } from "react-router-dom";
import { AuthProvider, useAuth } from "../context/AuthContext.jsx";

// Like ProtectedRoute in App.jsx: pages mount only once the stored session is restored.
const SessionReady = ({ children }) => {
  const { loading } = useAuth();
  return loading ? null : children;
};

/** Renders a page inside the router and auth context, optionally signed in as `user`. */
export const renderPage = (ui, { user } = {}) => {
  if (user) {
    localStorage.setItem("nexus_token", "test-token");
    localStorage.setItem("nexus_user", JSON.stringify(user));
  }
  return render(
    <MemoryRouter>
      <AuthProvider>
        <SessionReady>{ui}</SessionReady>
      </AuthProvider>
    </MemoryRouter>
  );
};
