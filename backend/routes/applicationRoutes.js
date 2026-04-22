import express from "express";
import { createApplication,getApplications,approveApplication,rejectApplication,uploadDocument } from "../controllers/applicationController.js";
import { protect } from "../middleware/authMiddleware.js";
import upload from "../middleware/uploadMiddleware.js";

const router = express.Router();

// student creates application
router.post("/", protect, createApplication);

router.get("/", protect, getApplications);
router.put("/:id/approve", protect, approveApplication);
router.put("/:id/reject", protect, rejectApplication);

router.post(
  "/:id/upload",
  protect,
  upload.single("document"),
  uploadDocument
);

export default router;