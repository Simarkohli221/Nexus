import { Link } from "react-router-dom";
export default function NotFound() {
  return (
    <div className="min-h-screen flex flex-col items-center justify-center text-center p-8">
      <div className="text-6xl font-bold mb-2">404</div>
      <p className="text-nexus-muted mb-6">This page doesn't exist.</p>
      <Link to="/" className="nx-btn-primary">Go home</Link>
    </div>
  );
}
