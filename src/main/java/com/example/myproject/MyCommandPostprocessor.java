package com.example.myproject;

import java.util.HashMap;
import java.util.Map;

import org.yamcs.YConfiguration;
import org.yamcs.cmdhistory.CommandHistoryPublisher;
import org.yamcs.commanding.PreparedCommand;
import org.yamcs.tctm.CcsdsSeqCountFiller;
import org.yamcs.tctm.CommandPostprocessor;
import org.yamcs.utils.ByteArrayUtils;

/**
 * Component capable of modifying command binary before passing it to the link
 * for further dispatch.
 * <p>
 * A single instance of this class is created, scoped to the link udp-out.
 * <p>
 * This is specified in the configuration file yamcs.myproject.yaml:
 * 
 * <pre>
 * ...
 * dataLinks:
 *   - name: udp-out
 *     class: org.yamcs.tctm.UdpTcDataLink
 *     stream: tc_realtime
 *     host: localhost
 *     port: 10025
 *     commandPostprocessorClassName: com.example.myproject.MyCommandPostprocessor
 * ...
 * </pre>
 */
public class MyCommandPostprocessor implements CommandPostprocessor {

    // customized below
    // private CcsdsSeqCountFiller seqFiller = new CcsdsSeqCountFiller();
    private CommandHistoryPublisher commandHistory;

    // Constructor used when this postprocessor is used without YAML configuration
    public MyCommandPostprocessor(String yamcsInstance) {
        this(yamcsInstance, YConfiguration.emptyConfig());
    }

    // Constructor used when this postprocessor is used with YAML configuration
    // (commandPostprocessorClassArgs)
    public MyCommandPostprocessor(String yamcsInstance, YConfiguration config) {
    }

    // Called by Yamcs during initialization
    @Override
    public void setCommandHistoryPublisher(CommandHistoryPublisher commandHistory) {
        this.commandHistory = commandHistory;
    }

    // ----------------------------------------------------------------
    // Custom CcsdsSeqCountFiller implementation
    // ----------------------------------------------------------------
    static Map<Integer, Integer> seqCounts = new HashMap<Integer, Integer>();
    static final int TC_HEADER_LENGTH = 5;
    static final int TC_TRAILER_LENGTH = 2;
    static final int SP_HEADER_LENGTH = 6;
    static final int SP_HEADER_LENGTH_TOKEN_OFFSET = 4;

    /**
     * generate a new ccsds primary header sequence count for the given apid
     * 
     * @param apid
     * @return
     */
    private synchronized int getSeqCount(int apid) {
        int seqCount = 0;
        if (seqCounts.containsKey(apid)) {
            seqCount = seqCounts.get(apid);
        }
        seqCount = (seqCount + 1) % (1 << 14);
        seqCounts.put(apid, seqCount);
        return seqCount;
    }

    /**
     * generates a sequence count and fills it in
     * 
     * @param packet
     * @return returns the generated sequence count
     */
    public int fill_custom(byte[] packet) {
        int apidseqcount = ByteArrayUtils.decodeInt(packet, TC_HEADER_LENGTH);

        int apid = (apidseqcount >> 16) & 0x07FF;
        int seqFlags = apidseqcount >>> 14;

        int seqCount = getSeqCount(apid);

        ByteArrayUtils.encodeUnsignedShort((short) ((seqFlags << 14) | seqCount), packet, TC_HEADER_LENGTH + 2);

        return seqCount;
    }
    // ----------------------------------------------------------------
    // End Custom CcsdsSeqCountFiller implementation
    // ----------------------------------------------------------------

    // Called by Yamcs *after* a command was submitted, but *before* the link
    // handles it.
    // This method must return the (possibly modified) packet binary.
    @Override
    public byte[] process(PreparedCommand pc) {
        byte[] binary = pc.getBinary();

        // Set CCSDS packet length, minus one as per CCSDS standard
        int spacePacketLength = binary.length - SP_HEADER_LENGTH - TC_HEADER_LENGTH - TC_TRAILER_LENGTH - 1;
        ByteArrayUtils.encodeUnsignedShort(spacePacketLength,
                binary,
                TC_HEADER_LENGTH + SP_HEADER_LENGTH_TOKEN_OFFSET);

        // Set CCSDS sequence count
        int seqCount = fill_custom(binary);

        // Publish the sequence count to Command History. This has no special
        // meaning to Yamcs, but it shows how to store custom information specific
        // to a command.
        commandHistory.publish(pc.getCommandId(), "ccsds-seqcount", seqCount);

        // Since we modified the binary, update the binary in Command History too.
        commandHistory.publish(pc.getCommandId(), PreparedCommand.CNAME_BINARY, binary);

        StringBuilder hexString = new StringBuilder();
        for (byte b : binary) {
            hexString.append(String.format("%02X", b));
        }
        System.out.println("Command processed: HEX=" + hexString.toString());

        return binary;
    }
}
