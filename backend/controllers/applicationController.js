import Application from "../models/Application.js";
import fs from "fs";
import { createRequire } from "module";
const require = createRequire(import.meta.url);
import * as pdfjsLib from "pdfjs-dist/legacy/build/pdf.mjs";
const pdfParse = require("pdf-parse");
import Tesseract from "tesseract.js";
import { analyzeDocument } from "../utils/aiService.js";
import sharp from "sharp";

const extractText = async (filePath, mimetype) => {
  try {
    // 📄 PDF (keep same)
    if (mimetype === "application/pdf") {

      const dataBuffer = new Uint8Array(fs.readFileSync(filePath));
      
      const pdf = await pdfjsLib.getDocument({ data: dataBuffer }).promise;
      
      let fullText = "";
      
      for (let i = 1; i <= pdf.numPages; i++) {
        const page = await pdf.getPage(i);
        const content = await page.getTextContent();
      
        let lastY = null;
        let pageText = "";
      
        for (const item of content.items) {
          // 👇 new line detection based on Y position
          if (lastY !== null && Math.abs(item.transform[5] - lastY) > 5) {
            pageText += "\n";
          }
      
          pageText += item.str + " ";
          lastY = item.transform[5];
        }
      
        fullText += pageText + "\n";
      }
      
      if (fullText.trim().length > 50) {
        return fullText;
      }
    
      // ❌ scanned PDF → fallback OCR
      console.log("Scanned PDF → using OCR");
    
      const result = await Tesseract.recognize(filePath, "eng");
      return result.data.text;
    }
    // 🖼️ IMAGE OCR (FIXED)
    if (
      mimetype === "image/png" ||
      mimetype === "image/jpeg" ||
      mimetype === "image/jpg"
    ) {
      const processedPath = filePath + "-processed.png";

      // 🔥 STEP 1: improve image
      await sharp(filePath)
      .resize(1200) // improve resolution
      .grayscale()
      .threshold(150) // 🔥 key fix
      .sharpen()
      .toFile(processedPath);

      // 🔥 STEP 2: better OCR config
      const result = await Tesseract.recognize(
        processedPath,
        "eng",
        {
          logger: m => console.log(m),
          tessedit_pageseg_mode: 6
        }
      );
      // 🔥 STEP 3: clean text
      return result.data.text
      .replace(/[^\x00-\x7F]/g, "") // remove weird chars
      .replace(/\n+/g, " ")
      .replace(/\s+/g, " ")
      .trim();
    }

    return "Unsupported file type";
  } catch (error) {
    console.log("Text Extraction Error:", error.message);
    return "";
  }
};
// CREATE APPLICATION
export const createApplication = async (req, res) => {
  try {
    // only students can create
    if (req.user.role !== "student") {
      return res.status(403).json({ message: "Only students can create applications" });
    }

    // block if existing active app
    const existing = await Application.findOne({
      studentId: req.user.id,
      status: { $in: ["pending", "blocked"] }
    });

    if (existing) {
      return res.status(400).json({
        message: "You already have an active application"
      });
    }

    const application = await Application.create({
      studentId: req.user.id,
      status: "pending",
      currentStage: "lab",
      timeline: [
        {
          role: "student",
          action: "created",
          comment: "Application submitted"
        }
      ]
    });

    res.status(201).json({
      message: "Application created successfully",
      application
    });

  } catch (error) {
    res.status(500).json({ message: error.message });
  }
};
// GET APPLICATIONS (ROLE-BASED)
export const getApplications = async (req, res) => {
  try {
    let applications;

    const role = req.user.role;

    if (role === "student") {
      applications = await Application.find({
        studentId: req.user.id
      });
    } 
    
    else if (role === "lab") {
      applications = await Application.find({
        currentStage: "lab",
        status: "pending"
      });
    } 
    
    else if (role === "hod") {
      applications = await Application.find({
        currentStage: "hod",
        status: "pending"
      });
    } 
    
    else if (role === "principal") {
      applications = await Application.find({
        currentStage: "principal",
        status: "pending"
      });
    }

    res.json(applications);

  } catch (error) {
    res.status(500).json({ message: error.message });
  }
};
import Dues from "../models/Dues.js";

export const approveApplication = async (req, res) => {
  try {
    const application = await Application.findById(req.params.id);

    if (!application) {
      return res.status(404).json({ message: "Application not found" });
    }

    const role = req.user.role;

    // ❌ Prevent approving already completed apps
    if (application.status === "approved") {
      return res.status(400).json({
        message: "Application already approved"
      });
    }

    if (application.status === "rejected") {
      return res.status(400).json({
        message: "Application already rejected"
      });
    }

    // 🔒 Ensure correct stage approval
    if (application.currentStage !== role) {
      return res.status(403).json({
        message: "You are not allowed to approve at this stage"
      });
    }

    // 🔍 STEP 1: DOCUMENT CHECK
    const requiredDocs = ["id", "library", "lab"];

    const uploadedTypes = application.documents.map(doc => doc.type);

    const missingDocs = requiredDocs.filter(
      doc => !uploadedTypes.includes(doc)
    );

    if (missingDocs.length > 0) {
      return res.status(400).json({
        message: `Missing documents: ${missingDocs.join(", ")}`
      });
    }

    // 🔥 STEP 2: DUES CHECK (MOST IMPORTANT FIX)
    const dues = await Dues.findOne({ studentId: application.studentId });

    if (dues && (dues.libraryDue > 0 || dues.labDue > 0 || dues.feesDue > 0)) {
      return res.status(400).json({
        message: "Clear pending dues before approval",
        dues
      });
    }

    // 🤖 STEP 3: AI ISSUE CHECK
    const issues = application.aiAnalysis?.issues || [];

    const criticalKeywords = [
      "fake",
      "invalid",
      "mismatch",
      "not cleared",
      "pending",
      "outstanding",
      "dues",
      "fine"
    ];

    const hasCriticalIssue = issues.some(issue =>
      criticalKeywords.some(keyword =>
        issue.toLowerCase().includes(keyword)
      )
    );

    // 🚨 AUTO REJECT
    if (hasCriticalIssue) {
      application.status = "rejected";

      application.timeline.push({
        role,
        action: "auto-rejected",
        comment: "AI detected critical issues"
      });

      await application.save();

      return res.status(400).json({
        message: "Application rejected due to critical document issues",
        application
      });
    }

    // 🔁 WORKFLOW
    if (role === "lab") {
      application.currentStage = "hod";
    } 
    else if (role === "hod") {
      application.currentStage = "principal";
    } 
    else if (role === "principal") {
      application.status = "approved";
      application.currentStage = "completed";
    }

    // 🧾 Timeline
    application.timeline.push({
      role,
      action: "approved",
      comment: `${role} approved the application`
    });

    await application.save();

    res.json({
      message: "Application approved successfully",
      application
    });

  } catch (error) {
    res.status(500).json({ message: error.message });
  }
};
export const rejectApplication = async (req, res) => {
  try {
    const application = await Application.findById(req.params.id);

    if (!application) {
      return res.status(404).json({ message: "Application not found" });
    }

    const role = req.user.role;

    // ❌ Prevent rejecting approved apps
    if (application.status === "approved") {
      return res.status(400).json({
        message: "Cannot reject an already approved application"
      });
    }

    // ❌ Prevent double rejection
    if (application.status === "rejected") {
      return res.status(400).json({
        message: "Application already rejected"
      });
    }

    // 🔒 Stage check
    if (application.currentStage !== role) {
      return res.status(403).json({
        message: "You are not allowed to reject at this stage"
      });
    }

    const { reason } = req.body;

    application.status = "rejected";

    application.timeline.push({
      role,
      action: "rejected",
      comment: reason || "No reason provided"
    });

    await application.save();

    res.json({
      message: "Application rejected successfully",
      application
    });

  } catch (error) {
    res.status(500).json({ message: error.message });
  }
};
// UPLOAD DOCUMENT
export const uploadDocument = async (req, res) => {
  try {
    const application = await Application.findById(req.params.id);

    if (!application) {
      return res.status(404).json({ message: "Application not found" });
    }

    // 🔒 Only students can upload
    if (req.user.role !== "student") {
      return res.status(403).json({ message: "Only students can upload documents" });
    }

    // 🔒 Only owner can upload
    if (application.studentId.toString() !== req.user.id) {
      return res.status(403).json({ message: "Not authorized" });
    }

    // ❌ Prevent upload after final state
    if (["approved", "rejected"].includes(application.status)) {
      return res.status(400).json({
        message: "Cannot upload documents after application is finalized"
      });
    }

    const file = req.file;

    if (!file) {
      return res.status(400).json({ message: "No file uploaded" });
    }

    // Ensure documents array exists
    if (!Array.isArray(application.documents)) {
      application.documents = [];
    }

    // Limit documents
    if (application.documents.length >= 3) {
      return res.status(400).json({
        message: "All required documents already uploaded"
      });
    }

    // 🔒 Validate document type
    const allowedTypes = ["id", "library", "lab"];

    // 🔒 Step 1: Validate type
    if (!allowedTypes.includes(req.body.type)) {
      return res.status(400).json({
        message: "Invalid document type"
      });
    }
    
    // 🔒 Step 2: Prevent duplicate type
    const alreadyExists = application.documents.some(
      doc => doc.type === req.body.type
    );
    
    if (alreadyExists) {
      return res.status(400).json({
        message: `${req.body.type} document already uploaded`
      });
    }

    // 📄 Save document
    const newDoc = {
      name: file.originalname,
      url: file.path.replace(/\\/g, "/"),
      type: req.body.type
    };

    application.documents.push(newDoc);
    application.markModified("documents");

    // 🔍 Extract text (PDF + OCR)
    let text = await extractText(file.path, file.mimetype);

if (!text || text.trim().length < 20) {
  text = "LOW_OCR_QUALITY";
}

console.log("Extracted Text:", text.slice(0, 200));

    // 🤖 AI analysis
    let aiResult = {
      document_type: "unknown",
      summary: "No analysis",
      issues: []
    };

    try {
      aiResult = await analyzeDocument(text);
    } catch (err) {
      console.log("AI Error:", err.message);
    }

    // 💾 Save AI result
    if (!application.aiAnalysis || !application.aiAnalysis.document_type) {
      application.aiAnalysis = aiResult;
    } else {
      application.aiAnalysis.issues = [
        ...(application.aiAnalysis.issues || []),
        ...(aiResult.issues || [])
      ];
    }

    // 💾 Save application
    await application.save();

    return res.json({
      message: "Document uploaded successfully",
      application
    });

  } catch (error) {
    console.error("Upload Error:", error);
    return res.status(500).json({ message: error.message });
  }
};