import fs from "fs";
import csv from "csv-parser";
import Dues from "../models/Dues.js";

export const uploadCSV = async (req, res) => {
  try {
    if (!req.file) {
      return res.status(400).json({ message: "No file uploaded" });
    }

    const results = [];

    fs.createReadStream(req.file.path)
      .pipe(csv())
      .on("data", (data) => results.push(data))
      .on("end", async () => {
        for (const row of results) {
          await Dues.findOneAndUpdate(
            { studentId: row.studentId },
            {
              libraryDue: Number(row.libraryDue),
              labDue: Number(row.labDue),
              feesDue: Number(row.feesDue),
              status: "pending"
            },
            { upsert: true }
          );
        }

        res.json({
          message: "CSV uploaded and dues updated",
          count: results.length
        });
      });

  } catch (error) {
    res.status(500).json({ message: error.message });
  }
};