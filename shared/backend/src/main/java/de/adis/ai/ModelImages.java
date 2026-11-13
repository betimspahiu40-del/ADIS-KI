package de.adis.ai;
import java.nio.file.*;import java.io.*;import javax.imageio.ImageIO;import java.awt.image.BufferedImage;

/** Preserve originals in the workspace; bound provider images without loading huge bitmaps. */
final class ModelImages {
    static byte[] read(Path path)throws IOException {
        if(Files.size(path)<=2*1024*1024)return Files.readAllBytes(path);
        try(var input=ImageIO.createImageInputStream(path.toFile())){
            var readers=ImageIO.getImageReaders(input);if(!readers.hasNext())throw new IOException("Für große Chat-Bilder JPEG oder PNG verwenden");var reader=readers.next();
            try{reader.setInput(input,true,true);int width=reader.getWidth(0),height=reader.getHeight(0);if(width<1||height<1||width>100000||height>100000)throw new IOException("Ungültige Bildabmessungen");
                var params=reader.getDefaultReadParam();int sample=Math.max(1,(Math.max(width,height)+1279)/1280);params.setSourceSubsampling(sample,sample,0,0);var image=reader.read(0,params);
                var rgb=new BufferedImage(image.getWidth(),image.getHeight(),BufferedImage.TYPE_INT_RGB);var graphics=rgb.createGraphics();try{graphics.setColor(java.awt.Color.WHITE);graphics.fillRect(0,0,rgb.getWidth(),rgb.getHeight());graphics.drawImage(image,0,0,null);}finally{graphics.dispose();image.flush();}
                var out=new ByteArrayOutputStream();try{if(!ImageIO.write(rgb,"jpeg",out))throw new IOException("Bild nicht konvertierbar");}finally{rgb.flush();}return out.toByteArray();
            }finally{reader.dispose();}
        }
    }
}
