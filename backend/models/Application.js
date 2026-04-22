import mongoose from "mongoose";

// 🔥 Sub-schema for documents (VERY IMPORTANT FIX)
const documentSchema = new mongoose.Schema(
  {
    url: {
      type: String,
      required: true
    },
    name: {
      type: String,
      required: true
    },
    type: {
      type: String,
      enum: ["id", "library", "lab"],
      required: true
    }
  },
  { _id: false } // prevents extra _id for each document
);

const applicationSchema = new mongoose.Schema(
  {
    studentId: {
      type: mongoose.Schema.Types.ObjectId,
      ref: "User",
      required: true
    },

    status: {
      type: String,
      enum: ["pending", "approved", "rejected", "blocked"],
      default: "pending"
    },

    currentStage: {
      type: String,
      enum: ["lab", "hod", "principal", "completed"],
      default: "lab"
    },

    // ✅ FIXED documents field
    documents: {
      type: [documentSchema],
      default: []
    },

    aiAnalysis: {
      summary: String,
      document_type: String,
      issues: [String]
    },

    timeline: [
      {
        role: String,
        action: String,
        comment: String,
        date: {
          type: Date,
          default: Date.now
        }
      }
    ]
  },
  { timestamps: true }
);

// ✅ Safe export (prevents model overwrite issues)
export default mongoose.models.Application ||
  mongoose.model("Application", applicationSchema);