import express from "express";
import dotenv from "dotenv";

dotenv.config();
import cors from "cors";
import multer from "multer";
import connectDB from "./config/db.js";

import authRoutes from "./routes/authRoutes.js";
import applicationRoutes from "./routes/applicationRoutes.js";
import duesRoutes from "./routes/duesRoutes.js";
import paymentRoutes from "./routes/paymentRoutes.js";

const app = express();
connectDB();

app.use(cors());
app.use(express.json());

// ✅ ROUTES
app.use("/api/auth", authRoutes);
app.use("/api/applications", applicationRoutes);
app.use("/api/dues", duesRoutes);
app.use("/api/payment", paymentRoutes);

// ✅ Serve uploads
app.use("/uploads", express.static("uploads"));

// ✅ ROOT
app.get("/", (req, res) => {
  res.send("API running...");
});

// ✅ ERROR HANDLER
app.use((err, req, res, next) => {
  console.error(err);

  if (err instanceof multer.MulterError) {
    return res.status(400).json({ message: err.message });
  }

  return res.status(500).json({ message: err.message || "Server error" });
});

const PORT = process.env.PORT || 5000;

app.listen(PORT, () => {
  console.log(`Server running on port ${PORT}`);
});