import Application from "../models/Application.js";

export const verifyCertificate = async (req, res) => {
  try {
    const application = await Application.findById(req.params.id).populate("studentId");

    if (!application) {
      return res.status(404).json({
        valid: false,
        message: "Certificate not found"
      });
    }

    if (application.status !== "approved") {
      return res.status(400).json({
        valid: false,
        message: "Certificate not valid"
      });
    }

    res.json({
      valid: true,
      studentName: application.studentId.name,
      email: application.studentId.email,
      applicationId: application._id,
      status: application.status
    });

  } catch (error) {
    res.status(500).json({ message: error.message });
  }
};