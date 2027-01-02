// SPDX-License-Identifier: UNLICENSED
pragma solidity ^0.8.26;

/// Proposed interfaces (B-06). Not compiled, not deployed. Spec: ../blockchain-contract-spec.md
///
/// The card contract also provides ERC-165, ERC-721, ERC-721 Metadata, ERC-4906,
/// AccessControl and Pausable; their functions, events and errors are not repeated here.
///
/// requestId = keccak256(UTF-8 bytes of the platform idempotency key)
/// adcRef    = keccak256(the 16 raw bytes of the ADC UUID)
interface ICollectbCard {
    struct MintItem {
        bytes32 adcRef;
        address to;
        bytes32 issuanceHash; // SHA-256, salted
        bytes32 initialPassportHash; // SHA-256
    }

    struct RevealItem {
        uint256 tokenId;
        string uri;
        bytes32 metadataHash; // SHA-256 over the RFC 8785 form of the metadata file
        bytes32 salt; // emitted only, never stored
    }

    struct Request {
        bytes32 digest; // zero: never applied
        uint64 blockNumber;
    }

    event BatchMinted(bytes32 indexed requestId, uint256 firstTokenId, uint256 count);
    event CardMinted(uint256 indexed tokenId, bytes32 indexed adcRef, bytes32 issuanceHash, bytes32 initialPassportHash);
    event BatchTransferred(bytes32 indexed requestId, address indexed from, address indexed to, uint256[] tokenIds);
    event BatchBurned(bytes32 indexed requestId, uint256[] tokenIds);
    event CardRevealed(uint256 indexed tokenId, string uri, bytes32 metadataHash, bytes32 salt);
    event BatchRevealed(bytes32 indexed requestId, uint256 count);
    event CardReleased(bytes32 indexed requestId, uint256 indexed tokenId, address indexed to);

    error RequestAlreadyApplied(bytes32 requestId); // same id, same operation and content
    error RequestIdConflict(bytes32 requestId); // same id, other operation or content
    error InvalidBatchSize(uint256 size);
    error ZeroValue();
    error AdcAlreadyMinted(bytes32 adcRef, uint256 tokenId);
    error UnknownToken(uint256 tokenId); // never minted, or burned where a live token is needed
    error NotOwnedBy(uint256 tokenId, address expected);
    error AlreadyRevealed(uint256 tokenId);
    error NotReleased(uint256 tokenId); // holder transfer or approval of a card still in custody
    error AlreadyReleased(uint256 tokenId);
    error NotRevealed(uint256 tokenId);

    function MINTER_ROLE() external view returns (bytes32);
    function TRANSFER_ROLE() external view returns (bytes32);
    function BURNER_ROLE() external view returns (bytes32);
    function REVEALER_ROLE() external view returns (bytes32);
    function RELEASER_ROLE() external view returns (bytes32);
    function PAUSER_ROLE() external view returns (bytes32);
    function MAX_BATCH() external view returns (uint256); // 100

    /// All or nothing. Token ids are sequential from 1, in item order.
    function mintBatch(bytes32 requestId, MintItem[] calldata items) external;

    /// All or nothing. Every token must be held by `from`.
    function transferBatch(bytes32 requestId, address from, address to, uint256[] calldata tokenIds) external;

    /// All or nothing, whoever holds the tokens. A token already burned is skipped;
    /// a never minted one reverts.
    function burnBatch(bytes32 requestId, uint256[] calldata tokenIds) external;

    /// All or nothing. Once per token; the URI can never change afterwards.
    function revealBatch(bytes32 requestId, RevealItem[] calldata items) external;

    function pause() external;
    function unpause() external; // DEFAULT_ADMIN_ROLE
    /// Marks one revealed card as released and moves it from `from` to `to`, in one step. One way: nothing clears the
    /// mark. Only a released card accepts the standard ERC-721 transfers and approve from its holder.
    /// Reverts if `to` is zero, `from` or this contract. The mark is written before a safe transfer to `to`.
    function release(bytes32 requestId, uint256 tokenId, address from, address to) external; // RELEASER_ROLE
    function isReleased(uint256 tokenId) external view returns (bool);

    function request(bytes32 requestId) external view returns (Request memory);
    function tokenOfAdc(bytes32 adcRef) external view returns (uint256); // 0: none; kept after a burn
    function anchorsOf(uint256 tokenId) external view returns (bytes32 issuanceHash, bytes32 initialPassportHash);
    function metadataHashOf(uint256 tokenId) external view returns (bytes32); // zero while sealed
    function placeholderURI() external view returns (string memory); // set in the constructor, no setter
}

/// A separate contract, so checkpoints do not depend on the card contract.
/// Also provides AccessControl and Pausable.
interface ICollectbRegistry {
    struct Checkpoint {
        bytes32 root;
        uint32 leafCount;
        uint64 blockNumber;
    }

    event CheckpointAnchored(uint64 indexed sequence, bytes32 indexed requestId, bytes32 root, uint32 leafCount);

    error RequestAlreadyApplied(bytes32 requestId);
    error RequestIdConflict(bytes32 requestId);
    error WrongSequence(uint64 expected, uint64 given);
    error ZeroValue();

    function CHECKPOINTER_ROLE() external view returns (bytes32);
    function PAUSER_ROLE() external view returns (bytes32);

    /// `sequence` starts at 1 and has no gaps. A checkpoint is never changed or removed.
    function anchor(bytes32 requestId, uint64 sequence, bytes32 root, uint32 leafCount) external;

    function checkpoint(uint64 sequence) external view returns (Checkpoint memory);
    function latestSequence() external view returns (uint64);

    /// leaf = keccak256(bytes.concat(keccak256(abi.encode(adcRef, uint32 version, snapshotHash))))
    function verify(uint64 sequence, bytes32 adcRef, uint32 version, bytes32 snapshotHash, bytes32[] calldata proof)
        external
        view
        returns (bool);

    function pause() external;
    function unpause() external; // DEFAULT_ADMIN_ROLE
}
