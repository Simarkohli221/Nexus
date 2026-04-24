/** @type {import('tailwindcss').Config} */
export default {
  content: ["./index.html", "./src/**/*.{js,jsx}"],
  theme: {
    extend: {
      colors: {
        nexus: {
          bg: "#0b1020",
          panel: "#121a33",
          card: "#1a2347",
          border: "#293566",
          accent: "#5b8def",
          accent2: "#7c5cff",
          success: "#22c55e",
          warning: "#f59e0b",
          danger: "#ef4444",
          muted: "#8896c4",
        },
      },
      fontFamily: {
        sans: ["Inter", "ui-sans-serif", "system-ui"],
      },
      boxShadow: {
        glow: "0 10px 40px -10px rgba(91,141,239,0.45)",
      },
    },
  },
  plugins: [],
};
