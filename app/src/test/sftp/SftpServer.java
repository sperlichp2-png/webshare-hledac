import java.nio.file.Paths;
import java.util.List;
import org.apache.sshd.common.file.virtualfs.VirtualFileSystemFactory;
import org.apache.sshd.server.SshServer;
import org.apache.sshd.server.keyprovider.SimpleGeneratorHostKeyProvider;
import org.apache.sshd.sftp.server.SftpSubsystemFactory;

/** Zkušební SFTP disk pro testy: složka, soubor s klíčem, port (0 = volný). Vypíše port. */
public class SftpServer {
    public static void main(String[] a) throws Exception {
        SshServer s = SshServer.setUpDefaultServer();
        s.setHost("127.0.0.1");
        s.setPort(Integer.parseInt(a[2]));
        SimpleGeneratorHostKeyProvider k = new SimpleGeneratorHostKeyProvider(Paths.get(a[1]));
        k.setAlgorithm("RSA");
        s.setKeyPairProvider(k);
        s.setPasswordAuthenticator((u, p, x) -> u.equals("pavel") && p.equals("tajne"));
        s.setSubsystemFactories(List.of(new SftpSubsystemFactory()));
        s.setFileSystemFactory(new VirtualFileSystemFactory(Paths.get(a[0])));
        s.start();
        System.out.println("PORT " + s.getPort());
        // Skončí, když test zavře vstup.
        while (System.in.read() >= 0) { }
        System.exit(0);
    }
}
