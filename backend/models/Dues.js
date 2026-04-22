import mongoose from "mongoose";

const duesSchema = new mongoose.Schema(
  {
    studentId: {
      type: mongoose.Schema.Types.ObjectId,
      ref: "User",
      required: true,
      unique: true
    },

    libraryDue: {
      type: Number,
      default: 0
    },

    labDue: {
      type: Number,
      default: 0
    },

    feesDue: {
      type: Number,
      default: 0
    },

    status: {
      type: String,
      enum: ["pending", "cleared"],
      default: "pending"
    }
  },
  { timestamps: true }
);

export default mongoose.models.Dues || mongoose.model("Dues", duesSchema);