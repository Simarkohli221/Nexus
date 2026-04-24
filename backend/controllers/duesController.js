import Dues from "../models/Dues.js";

// ➕ Add or Update Dues
export const setDues = async (req, res) => {
  try {
    const { studentId, libraryDue, labDue, feesDue } = req.body;

    let dues = await Dues.findOne({ studentId });

    if (!dues) {
      dues = new Dues({ studentId, libraryDue, labDue, feesDue });
    } else {
      dues.libraryDue = libraryDue ?? dues.libraryDue;
      dues.labDue = labDue ?? dues.labDue;
      dues.feesDue = feesDue ?? dues.feesDue;
    }

    // 🔥 Auto status update
    if (dues.libraryDue > 0 || dues.labDue > 0 || dues.feesDue > 0) {
      dues.status = "pending";
    } else {
      dues.status = "cleared";
    }

    await dues.save();

    res.json({ message: "Dues updated", dues });

  } catch (error) {
    res.status(500).json({ message: error.message });
  }
};
gi

// 📥 Get dues of a student
export const getDues = async (req, res) => {
  try {
    const dues = await Dues.findOne({ studentId: req.params.studentId })
    .sort({ updatedAt: -1 });
    console.log("Requested studentId:", req.params.studentId);
    if (!dues) {
      return res.status(404).json({ message: "No dues record found" });
    }

    res.json(dues);

  } catch (error) {
    res.status(500).json({ message: error.message });
  }
};