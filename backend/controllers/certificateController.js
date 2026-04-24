import PDFDocument from "pdfkit";
import Application from "../models/Application.js";
import QRCode from "qrcode";

export const generateCertificate = async (req, res) => {
  try {
    const application = await Application.findById(req.params.id).populate("studentId");

    if (!application) {
      return res.status(404).json({ message: "Application not found" });
    }

    if (application.status !== "approved") {
      return res.status(400).json({
        message: "Certificate can only be generated after final approval"
      });
    }

    const doc = new PDFDocument();

    res.setHeader("Content-Type", "application/pdf");
    res.setHeader(
      "Content-Disposition",
      `attachment; filename=certificate_${application._id}.pdf`
    );

    doc.pipe(res);

    doc.fontSize(20).text("NO DUES CERTIFICATE", { align: "center" });
    doc.moveDown();

    doc.text("This is to certify that:");
    doc.moveDown();

    doc.text(`Name: ${application.studentId.name}`);
    doc.text(`Email: ${application.studentId.email}`);
    doc.text(`Application ID: ${application._id}`);
    doc.text(`Status: CLEARED`);
    doc.text(`Date: ${new Date().toLocaleDateString()}`);

    doc.moveDown(2);

    // 🔥 QR CODE
    const verifyUrl = `http://localhost:5000/api/verify/${application._id}`;
    const qrImage = await QRCode.toDataURL(verifyUrl);

    doc.image(qrImage, {
      fit: [150, 150],
      align: "center"
    });

    doc.moveDown();
    doc.text("Scan to verify certificate", { align: "center" });

    doc.moveDown(3);

    doc.text("Authorized Signature", { align: "right" });

    doc.end();

  } catch (error) {
    res.status(500).json({ message: error.message });
  }
};