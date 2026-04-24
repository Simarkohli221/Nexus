import archiver from "archiver";
import Application from "../models/Application.js";
import fs from "fs";
import path from "path";

export const downloadAll = async (req, res) => {
  try {
    const application = await Application.findById(req.params.id);

    if (!application) {
      return res.status(404).json({ message: "Application not found" });
    }

    // 🎯 Set response as ZIP
    res.attachment(`application_${application._id}.zip`);

    const archive = archiver("zip", {
      zlib: { level: 9 }
    });

    archive.pipe(res);

    // 📂 Add uploaded documents
    for (const doc of application.documents) {
      const filePath = path.resolve(doc.url);

      if (fs.existsSync(filePath)) {
        archive.file(filePath, { name: doc.name });
      }
    }

    // 📄 OPTIONAL: Add certificate if exists
    // (Only if already generated)
    const certPath = path.resolve(`uploads/certificate_${application._id}.pdf`);

    if (fs.existsSync(certPath)) {
      archive.file(certPath, {
        name: `certificate_${application._id}.pdf`
      });
    }

    await archive.finalize();

  } catch (error) {
    res.status(500).json({ message: error.message });
  }
};