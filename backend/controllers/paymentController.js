import Razorpay from "razorpay";
import crypto from "crypto";
import Dues from "../models/Dues.js";

const razorpay = new Razorpay({
  key_id: process.env.RAZORPAY_KEY_ID,
  key_secret: process.env.RAZORPAY_KEY_SECRET
});

export const createOrder = async (req, res) => {
  try {
    const { studentId } = req.body;

    const dues = await Dues.findOne({ studentId });

    if (!dues) {
      return res.status(404).json({ message: "No dues found" });
    }

    const amount =
      (dues.libraryDue + dues.labDue + dues.feesDue) * 100; // in paise

    if (amount <= 0) {
      return res.status(400).json({ message: "No pending dues" });
    }

    const options = {
      amount,
      currency: "INR",
      receipt: `receipt_${studentId}`
    };

    const order = await razorpay.orders.create(options);

    res.json({
      message: "Order created",
      order
    });

  } catch (error) {
    res.status(500).json({ message: error.message });
  }
};


// ✅ Verify Payment
export const verifyPayment = async (req, res) => {
  try {
    const {
      razorpay_order_id,
      razorpay_payment_id,
      razorpay_signature,
      studentId
    } = req.body;

    const body = razorpay_order_id + "|" + razorpay_payment_id;

    const expectedSignature = crypto
      .createHmac("sha256", process.env.RAZORPAY_KEY_SECRET)
      .update(body.toString())
      .digest("hex");

    if (expectedSignature !== razorpay_signature) {
      return res.status(400).json({ message: "Payment verification failed" });
    }

    // 🔥 Clear dues
    const dues = await Dues.findOne({ studentId });

    if (dues) {
      dues.libraryDue = 0;
      dues.labDue = 0;
      dues.feesDue = 0;
      dues.status = "cleared";
      await dues.save();
    }

    res.json({
      message: "Payment successful, dues cleared"
    });

  } catch (error) {
    res.status(500).json({ message: error.message });
  }
};