import express from "express";
import { setDues, getDues } from "../controllers/duesController.js";
import { protect } from "../middleware/authMiddleware.js";

const router = express.Router();

// Admin / Lab sets dues
router.post("/set", protect, setDues);
export default router;

// Get dues
router.get("/:studentId", protect, getDues);
