/*
 * Click nbfs://nbhost/SystemFileSystem/Templates/Licenses/license-default.txt to change this license
 * Click nbfs://nbhost/SystemFileSystem/Templates/Classes/Class.java to edit this template
 */
package pc_controller;

/**
 *
 * @author Adnane
 */
class TransferableImage implements java.awt.datatransfer.Transferable {
    private final java.awt.Image image;

    public TransferableImage(java.awt.Image image) {
        this.image = image;
    }

    @Override
    public Object getTransferData(java.awt.datatransfer.DataFlavor flavor)
            throws java.awt.datatransfer.UnsupportedFlavorException {
        if (flavor.equals(java.awt.datatransfer.DataFlavor.imageFlavor) && image != null) {
            return image;
        }
        throw new java.awt.datatransfer.UnsupportedFlavorException(flavor);
    }

    @Override
    public java.awt.datatransfer.DataFlavor[] getTransferDataFlavors() {
        return new java.awt.datatransfer.DataFlavor[] { java.awt.datatransfer.DataFlavor.imageFlavor };
    }

    @Override
    public boolean isDataFlavorSupported(java.awt.datatransfer.DataFlavor flavor) {
        return java.awt.datatransfer.DataFlavor.imageFlavor.equals(flavor);
    }
}
