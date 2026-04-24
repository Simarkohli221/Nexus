import express from "express";
import { uploadCSV } from "../controllers/csvController.js";
import upload from "../middleware/uploadMiddleware.js";
import { protect } from "../middleware/authMiddleware.js";

const router = express.Router();

// 🔒 NEW: role restriction
const allowLab = (req, res, next) => {
  if (req.user.role !== "lab") {
    return res.status(403).json({ message: "Only lab can upload CSV" });
  }
  next();
};

// 🔥 APPLY IT HERE
router.post("/upload", protect, allowLab, upload.single("file"), uploadCSV);

export default router;