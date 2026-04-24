import express from "express";
import { downloadAll } from "../controllers/zipController.js";
import { protect } from "../middleware/authMiddleware.js";

const router = express.Router();

router.get("/:id", protect, downloadAll);

export default router;