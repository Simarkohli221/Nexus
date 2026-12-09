package com.nexus.certificate;

import java.awt.Color;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import org.openpdf.text.Chunk;
import org.openpdf.text.Document;
import org.openpdf.text.DocumentException;
import org.openpdf.text.Element;
import org.openpdf.text.Font;
import org.openpdf.text.FontFactory;
import org.openpdf.text.Image;
import org.openpdf.text.PageSize;
import org.openpdf.text.Paragraph;
import org.openpdf.text.Phrase;
import org.openpdf.text.Rectangle;
import org.openpdf.text.pdf.PdfContentByte;
import org.openpdf.text.pdf.PdfPCell;
import org.openpdf.text.pdf.PdfPTable;
import org.openpdf.text.pdf.PdfWriter;
import org.springframework.stereotype.Component;

/**
 * Renders the No Dues certificate as a one-page A4 PDF (OpenPDF), with a QR code that links
 * to the public verification page.
 */
@Component
public class CertificatePdfGenerator {

    /** Dates are printed in Indian Standard Time, the institution's local time. */
    static final ZoneId ZONE = ZoneId.of("Asia/Kolkata");
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("d MMMM yyyy", Locale.ENGLISH)
            .withZone(ZONE);
    private static final Color ACCENT = new Color(0x1F, 0x3A, 0x8A);
    private static final Color MUTED = new Color(0x55, 0x5B, 0x66);
    private static final int QR_PIXELS = 300;

    private final CertificateProperties properties;

    public CertificatePdfGenerator(CertificateProperties properties) {
        this.properties = properties;
    }

    public byte[] render(CertificateData data) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        Document document = new Document(PageSize.A4, 56, 56, 56, 56);
        try {
            PdfWriter writer = PdfWriter.getInstance(document, out);
            document.addTitle("No Dues Certificate " + data.applicationId());
            document.addCreator(properties.institutionName());
            document.open();
            drawBorder(writer, document);

            Font institution = FontFactory.getFont(FontFactory.HELVETICA_BOLD, 18, Font.NORMAL, ACCENT);
            Font small = FontFactory.getFont(FontFactory.HELVETICA, 10, Font.NORMAL, MUTED);
            Font title = FontFactory.getFont(FontFactory.HELVETICA_BOLD, 24, Font.NORMAL, Color.BLACK);
            Font body = FontFactory.getFont(FontFactory.HELVETICA, 12, Font.NORMAL, Color.BLACK);
            Font bold = FontFactory.getFont(FontFactory.HELVETICA_BOLD, 12, Font.NORMAL, Color.BLACK);

            document.add(centered(properties.institutionName(), institution, 0));
            if (properties.institutionAddress() != null && !properties.institutionAddress().isBlank()) {
                document.add(centered(properties.institutionAddress(), small, 2));
            }
            document.add(centered("NO DUES CERTIFICATE", title, 28));

            Paragraph statement = new Paragraph(18);
            statement.setSpacingBefore(24);
            statement.setAlignment(Element.ALIGN_JUSTIFIED);
            statement.add(new Chunk("This is to certify that ", body));
            statement.add(new Chunk(data.studentName(), bold));
            statement.add(new Chunk(" has no outstanding dues with the library, the laboratories or the "
                    + "accounts office, and that the clearance application has been approved at every stage.", body));
            document.add(statement);

            PdfPTable details = new PdfPTable(new float[] {1.3f, 3f});
            details.setWidthPercentage(100);
            details.setSpacingBefore(22);
            row(details, "Student name", data.studentName(), bold, body);
            row(details, "Email", data.studentEmail(), bold, body);
            row(details, "Application ID", data.applicationId(), bold, body);
            row(details, "Status", "CLEARED", bold, body);
            row(details, "Approved on", DATE.format(data.approvedAt()), bold, body);
            row(details, "Issued on", DATE.format(data.issuedAt()), bold, body);
            document.add(details);

            if (!data.approvals().isEmpty()) {
                Paragraph history = new Paragraph("Approval history", bold);
                history.setSpacingBefore(18);
                document.add(history);
                PdfPTable approvals = new PdfPTable(new float[] {1.3f, 3f});
                approvals.setWidthPercentage(100);
                approvals.setSpacingBefore(4);
                for (CertificateData.Approval approval : data.approvals()) {
                    row(approvals, roleLabel(approval.role()), "Approved on " + DATE.format(approval.at()), body, body);
                }
                document.add(approvals);
            }

            PdfPTable footer = new PdfPTable(new float[] {1.3f, 1f});
            footer.setWidthPercentage(100);
            footer.setSpacingBefore(30);
            Image qr = Image.getInstance(QrCodes.png(data.verificationUrl(), QR_PIXELS));
            qr.scaleAbsolute(120, 120);
            PdfPCell qrCell = new PdfPCell();
            qrCell.setBorder(Rectangle.NO_BORDER);
            qrCell.addElement(qr);
            Paragraph scan = new Paragraph("Scan to verify certificate", small);
            qrCell.addElement(scan);
            Paragraph link = new Paragraph(data.verificationUrl(), FontFactory.getFont(FontFactory.HELVETICA, 7,
                    Font.NORMAL, MUTED));
            qrCell.addElement(link);
            footer.addCell(qrCell);

            PdfPCell signature = new PdfPCell();
            signature.setBorder(Rectangle.NO_BORDER);
            signature.setVerticalAlignment(Element.ALIGN_BOTTOM);
            Paragraph line = new Paragraph("______________________________", body);
            line.setAlignment(Element.ALIGN_RIGHT);
            line.setSpacingBefore(70);
            signature.addElement(line);
            Paragraph signed = new Paragraph("Authorized Signature", bold);
            signed.setAlignment(Element.ALIGN_RIGHT);
            signature.addElement(signed);
            Paragraph issuer = new Paragraph("Principal, " + properties.institutionName(), small);
            issuer.setAlignment(Element.ALIGN_RIGHT);
            signature.addElement(issuer);
            footer.addCell(signature);
            document.add(footer);

            Paragraph note = new Paragraph("This certificate was generated electronically. Its authenticity can be "
                    + "checked at the address encoded in the QR code.", small);
            note.setSpacingBefore(18);
            note.setAlignment(Element.ALIGN_CENTER);
            document.add(note);
        } catch (DocumentException | IOException ex) {
            throw new IllegalStateException("Certificate rendering failed", ex);
        } finally {
            if (document.isOpen()) {
                document.close();
            }
        }
        return out.toByteArray();
    }

    private static Paragraph centered(String text, Font font, float spacingBefore) {
        Paragraph paragraph = new Paragraph(text, font);
        paragraph.setAlignment(Element.ALIGN_CENTER);
        paragraph.setSpacingBefore(spacingBefore);
        return paragraph;
    }

    private static void row(PdfPTable table, String label, String value, Font labelFont, Font valueFont) {
        PdfPCell left = new PdfPCell(new Phrase(label, labelFont));
        PdfPCell right = new PdfPCell(new Phrase(value, valueFont));
        for (PdfPCell cell : new PdfPCell[] {left, right}) {
            cell.setBorder(Rectangle.BOTTOM);
            cell.setBorderColor(new Color(0xDD, 0xDF, 0xE4));
            cell.setPadding(6);
        }
        table.addCell(left);
        table.addCell(right);
    }

    private static String roleLabel(String role) {
        return switch (role) {
            case "lab" -> "Laboratory";
            case "hod" -> "Head of Department";
            case "principal" -> "Principal";
            default -> role;
        };
    }

    private static void drawBorder(PdfWriter writer, Document document) {
        PdfContentByte canvas = writer.getDirectContentUnder();
        Rectangle page = document.getPageSize();
        canvas.setColorStroke(ACCENT);
        canvas.setLineWidth(2.5f);
        canvas.rectangle(24, 24, page.getWidth() - 48, page.getHeight() - 48);
        canvas.stroke();
        canvas.setLineWidth(0.6f);
        canvas.rectangle(30, 30, page.getWidth() - 60, page.getHeight() - 60);
        canvas.stroke();
    }
}
